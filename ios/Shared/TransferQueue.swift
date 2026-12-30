import Foundation

/// Uploads files to a Kobo and tracks their progress. Two at a time: while
/// the Kobo converts one book, the next is already on its way.
@MainActor
final class TransferQueue: ObservableObject {
    struct Item: Identifiable {
        enum State: Equatable {
            case waiting, sending, processing, sent, skipped
            /// In the mailbox, for the Kobo to collect.
            case mailed
            case failed(String)
        }

        let id = UUID()
        var name: String
        var progress: Double = 0
        var state: State = .waiting
        /// What the Kobo did, e.g. "Converted to KEPUB · Details fixed".
        var note: String?
    }

    /// The Kobo adding the sent books to its library.
    enum Import { case running, finished, started, unavailable }

    @Published private(set) var items: [Item] = []
    @Published private(set) var isRunning = false
    @Published private(set) var importing: Import?
    /// Set when the Kobo asked for a PIN; the caller should ask and retry.
    @Published private(set) var needsPIN = false

    var failures: [String] {
        items.compactMap { if case let .failed(message) = $0.state { message } else { nil } }
    }

    /// Whether the books went to a mailbox instead of the Kobo itself.
    var isMailed: Bool { items.contains { $0.state == .mailed } }

    /// Lists the files as waiting, before the Kobo is ready for them.
    func prepare(_ files: [URL]) {
        items = files.map { Item(name: $0.lastPathComponent) }
        importing = nil
        needsPIN = false
        isRunning = true
    }

    func send(_ files: [URL], to client: KoboClient, securityScoped: Bool = false) async {
        prepare(files)
        // Lets a send that's under way go on for a while in the background.
        let background = BackgroundActivity("Sending books")
        defer {
            isRunning = false
            background.end()
        }

        await withTaskGroup(of: Void.self) { group in
            for (index, file) in files.enumerated() {
                if index >= 2 { await group.next() }
                if needsPIN || Task.isCancelled { break }
                group.addTask { await self.send(file, at: index, to: client, securityScoped: securityScoped) }
            }
        }
        if !Task.isCancelled, items.contains(where: { $0.state == .sent }) {
            importing = .running
            importing = switch await client.rescan() {
            case .finished: .finished
            case .started: .started
            case .unavailable: .unavailable
            }
        }
    }

    /// Leaves files in a Kobo's mailbox. It collects them when it's online.
    func send(_ files: [URL], to mailbox: Mailbox, of koboID: Kobo.ID, securityScoped: Bool = false) async {
        prepare(files)
        let background = BackgroundActivity("Sending books")
        defer {
            isRunning = false
            background.end()
        }
        for (file, item) in zip(files, items) {
            if Task.isCancelled { return }
            update(item.id) { $0.state = .sending }
            let scoped = securityScoped && file.startAccessingSecurityScopedResource()
            defer { if scoped { file.stopAccessingSecurityScopedResource() } }
            do {
                let sent = try await mailbox.send(file, as: file.lastPathComponent, progress: progress(of: item.id))
                SentBooks.add(.init(id: sent, name: file.lastPathComponent), for: koboID)
                update(item.id) { ($0.progress, $0.state) = (1, .mailed) }
            } catch {
                update(item.id) { $0.state = .failed(error.localizedDescription) }
            }
        }
    }

    private func update(_ id: UUID, _ change: (inout Item) -> Void) {
        guard let i = items.firstIndex(where: { $0.id == id }) else { return } // cleared
        change(&items[i])
    }

    private func progress(of id: UUID) -> @Sendable (Double) -> Void {
        { [weak self] fraction in
            Task { @MainActor in
                self?.update(id) {
                    guard $0.state == .sending, fraction >= 1 || fraction - $0.progress >= 0.01 else { return }
                    $0.progress = fraction
                    // Everything's sent; the Kobo is converting or looking up details.
                    if fraction >= 1 { $0.state = .processing }
                }
            }
        }
    }

    private func send(_ file: URL, at index: Int, to client: KoboClient, securityScoped: Bool) async {
        let id = items[index].id
        update(id) { $0.state = .sending }
        let scoped = securityScoped && file.startAccessingSecurityScopedResource()
        defer { if scoped { file.stopAccessingSecurityScopedResource() } }
        do {
            let result = try await client.upload(file, as: file.lastPathComponent, progress: progress(of: id))
            update(id) {
                $0.progress = 1
                $0.name = result.name
                $0.state = result.skipped == true ? .skipped : .sent
                $0.note = Self.note(for: result)
            }
        } catch {
            if (error as? KoboError)?.needsPIN == true { needsPIN = true }
            update(id) { $0.state = .failed(error.localizedDescription) }
        }
    }

    private static func note(for result: UploadResult) -> String? {
        var parts: [String] = []
        if result.converted == true { parts.append("Converted to KEPUB") }
        switch result.metadata {
        case "apple": parts.append("Details from Apple Books")
        case "openlibrary": parts.append("Details from Open Library")
        case "google": parts.append("Details from Google Books")
        case "hardcover": parts.append("Details from Hardcover")
        case "cleaned": parts.append("Name cleaned up")
        default: break
        }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    func clear() {
        items = []
        importing = nil
        isRunning = false
    }
}

/// Asks iOS for some time to finish when the app goes to the background.
/// Works in the Share extension too, unlike UIApplication's background tasks.
private final class BackgroundActivity: @unchecked Sendable {
    private let finished = DispatchSemaphore(value: 0)

    init(_ reason: String) {
        ProcessInfo.processInfo.performExpiringActivity(withReason: reason) { [finished] expired in
            // Holding on to this block is what keeps the app running.
            if expired { finished.signal() } else { finished.wait() }
        }
    }

    func end() { finished.signal() }
}
