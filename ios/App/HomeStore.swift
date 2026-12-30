import SwiftUI

/// Each Kobo's books and reading, kept apart by Kobo and remembered between
/// launches, so home is never empty while a Kobo wakes up.
@MainActor
final class HomeStore: ObservableObject {
    struct Snapshot: Codable {
        var books: [Book]
        var summary: ReadingSummary?
        var updated: Date
    }

    enum Problem: Equatable {
        case needsPIN
        case failed(String)
    }

    @Published private(set) var snapshots: [Kobo.ID: Snapshot] = [:]
    @Published private(set) var problems: [Kobo.ID: Problem] = [:]
    /// Books in each Kobo's mailbox.
    @Published private(set) var waiting: [Kobo.ID: [SentBooks.Book]] = [:]
    private var loads: [Kobo.ID: Task<Void, Never>] = [:]
    private static let key = "home"

    /// Shows what was there last time, until the Kobo answers.
    func restore(_ id: Kobo.ID) {
        if snapshots[id] == nil { snapshots[id] = DiskCache.value(Self.key, for: id) }
    }

    /// Loads books and reading. Calls while a load is running share it, unless
    /// something on the Kobo was just changed and it has to be a new one.
    func load(_ client: KoboClient, afterChange: Bool = false) async {
        let id = client.koboID
        if let running = loads[id] {
            await running.value
            if !afterChange { return }
        }
        let task = Task { await fetch(client) }
        loads[id] = task
        await task.value
        if loads[id] == task { loads[id] = nil }
    }

    private func fetch(_ client: KoboClient) async {
        let id = client.koboID
        do {
            async let books = retrying { try await client.books() }
            async let summary = try? retrying { try await client.reading() }
            let snapshot = try await Snapshot(books: books, summary: summary, updated: .now)
            snapshots[id] = snapshot
            problems[id] = nil
            DiskCache.save(snapshot, Self.key, for: id)
        } catch let error as KoboError where error.needsPIN {
            snapshots[id] = nil
            DiskCache.removeAll(for: id)
            problems[id] = .needsPIN
        } catch {
            problems[id] = .failed((error as? KoboError)?.message ?? "Couldn’t load books from this Kobo.")
        }
    }

    /// Asks the mailbox what's still there. Returns true if the Kobo collected
    /// something since last time.
    @discardableResult func loadWaiting(_ mailbox: Mailbox, for id: Kobo.ID) async -> Bool {
        let before = SentBooks.load(id)
        if waiting[id] == nil, !before.isEmpty { waiting[id] = before }
        guard let items = try? await mailbox.waiting().map(\.id) else { return false }
        let collected = Set(before.map(\.id)).subtracting(items)
        // Read again: more may have been sent while the mailbox answered.
        let sent = SentBooks.load(id).filter { !collected.contains($0.id) }
        if !collected.isEmpty { SentBooks.save(sent, for: id) }
        let known = Set(sent.map(\.id))
        waiting[id] = sent + items.filter { !known.contains($0) }.map { SentBooks.Book(id: $0, name: "") }
        return !collected.isEmpty
    }

    func forget(_ id: Kobo.ID) {
        waiting[id] = nil
        snapshots[id] = nil
        problems[id] = nil
        DiskCache.removeAll(for: id)
    }

    /// Takes a book out of the reading lists right away; `load` confirms it.
    func hide(_ book: ReadingBook, on id: Kobo.ID) {
        snapshots[id]?.summary?.hide(book)
    }

    func remove(_ book: Book, on id: Kobo.ID) {
        snapshots[id]?.books.removeAll { $0.name == book.name }
    }

    /// Tries again once: right after a restart the Kobo is busy importing
    /// books for a moment, and early requests can fail.
    private func retrying<T>(_ request: () async throws -> T) async throws -> T {
        do {
            return try await request()
        } catch let error as KoboError where error.needsPIN {
            throw error
        } catch {
            try await Task.sleep(for: .seconds(1.5))
            return try await request()
        }
    }
}
