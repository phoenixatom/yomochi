import SwiftUI

/// Home: the selected Kobo, what's being read, stats, and the way into the
/// library. Switch Kobos from the title menu.
struct ContentView: View {
    @StateObject private var finder = KoboFinder()
    @StateObject private var transfers = TransferQueue()
    @AppStorage("selectedKobo") private var selectedID = ""
    @StateObject private var store = HomeStore()
    @State private var clients: [Kobo.ID: KoboClient] = [:]
    @State private var sending: Task<Void, Never>?
    @State private var alert: String?
    @State private var choosingFiles = false
    @State private var showSettings = false
    @State private var addingKobo = false
    /// The Kobo that asked for a PIN, and the files to send once it's entered.
    @State private var pinPrompt: Kobo?
    @State private var pendingFiles: [URL] = []
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.openURL) private var openURL

    private var selected: Kobo? {
        finder.kobos.first { $0.id == selectedID } ?? finder.kobos.first
    }

    private func model(_ kobo: Kobo) -> String { finder.info[kobo.id]?.model ?? kobo.model }

    private func name(_ kobo: Kobo) -> String { finder.name(of: kobo) }

    var body: some View {
        NavigationStack {
            ScrollView {
                if let selected {
                    home(selected)
                } else {
                    searchingView
                        .padding(.top, 90)
                }
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle(selected.map(name) ?? "Yomochi")
            .navigationSubtitle(plainSubtitle)
            .toolbarTitleDisplayMode(.inlineLarge)
            .toolbarTitleMenu {
                if finder.kobos.count > 1 {
                    Picker("Kobo", selection: Binding { selected?.id ?? "" } set: { selectedID = $0 }) {
                        ForEach(finder.kobos) { Text(switcherName($0)).tag($0.id) }
                    }
                    .pickerStyle(.inline)
                }
            }
            .refreshable { await reload() }
            .toolbar {
                if selected != nil {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button("Settings", systemImage: "gearshape") { showSettings = true }
                    }
                    // Under the large title: battery and space, with icons.
                    ToolbarItem(placement: .largeSubtitle) {
                        statusLine
                    }
                }
            }
            .safeAreaBar(edge: .bottom) {
                if selected != nil {
                    Button {
                        choosingFiles = true
                    } label: {
                        Label("Send Books", systemImage: "plus")
                            .font(.headline)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 6)
                    }
                    .buttonStyle(.glassProminent)
                    .controlSize(.large)
                    .disabled(transfers.isRunning)
                    .padding(.bottom, 8)
                }
            }
            .fileImporter(isPresented: $choosingFiles, allowedContentTypes: BookName.types,
                          allowsMultipleSelection: true) { result in
                if case let .success(files) = result {
                    send(files)
                }
            }
            .sheet(isPresented: $showSettings, onDismiss: { Task { await loadBooks(afterChange: true) } }) {
                if let selected {
                    SettingsView(kobo: selected, name: name(selected), model: model(selected), finder: finder, add: add) {
                        store.forget(selected.id)
                        clients[selected.id] = nil
                        finder.forget(selected)
                    }
                }
            }
            .sheet(isPresented: $addingKobo) { AddKoboView(add: add) }
            .alert(alert ?? "", isPresented: Binding { alert != nil } set: { if !$0 { alert = nil } }) {}
            .sheet(item: $pinPrompt) { kobo in
                PINEntryView(title: "Enter PIN",
                             message: "\(name(kobo)) has a PIN. You can see it under Yomochi status in the Kobo’s menu.",
                             button: "Unlock") { pin in
                    await unlock(kobo, with: pin)
                }
            }
        }
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            finder.start()
            await finder.watchSleeping()
        }
        // Loads when a Kobo is selected, wakes up, or the app comes back.
        .task(id: LoadTrigger(kobo: selected, asleep: selected.map(isAsleep) ?? false, active: scenePhase == .active)) {
            guard let selected, scenePhase == .active else { return }
            store.restore(selected.id)
            await loadBooks()
            await watchMailbox(selected)
        }
        .onChange(of: scenePhase) { old, phase in
            if phase == .active, old == .background { Task { await finder.refreshAll() } }
        }
    }

    private struct LoadTrigger: Equatable {
        let kobo: Kobo?
        let asleep, active: Bool
    }

    private func isAsleep(_ kobo: Kobo) -> Bool { finder.unreachable.contains(kobo.id) }

    // MARK: Home

    private func home(_ kobo: Kobo) -> some View {
        VStack(spacing: 14) {
            if finder.kobos.count > 1 {
                koboSwitcher(selected: kobo)
                    .padding(.bottom, 4)
            }
            if !transfers.items.isEmpty {
                TransferCard(queue: transfers, asleep: isAsleep(kobo) && finder.mailbox(for: kobo) == nil ? name(kobo) : nil,
                             cancel: cancelSending)
                    .transition(.move(edge: .top).combined(with: .opacity))
                    .padding(.bottom, 10)
            }

            if let waiting = store.waiting[kobo.id], !waiting.isEmpty {
                WaitingCard(books: waiting)
                    .padding(.bottom, 10)
            }

            if kobo.linkOnly {
                MascotMessage(image: "MascotReading", title: "Send from Anywhere",
                              message: "Books you send wait online, encrypted, until \(name(kobo)) is on Wi‑Fi. When you’re both on the same Wi‑Fi, its library and your reading show up here.",
                              size: 170)
                    .padding(.vertical, 30)
            } else if store.problems[kobo.id] == .needsPIN {
                message("\(name(kobo)) Has a PIN", "Enter it to see and send books.", button: "Enter PIN") {
                    pinPrompt = kobo
                }
            } else if let snapshot = store.snapshots[kobo.id] {
                // While the Kobo sleeps, this is what was there last time.
                if snapshot.books.isEmpty, snapshot.summary?.reading.isEmpty != false {
                    if transfers.items.isEmpty, store.waiting[kobo.id]?.isEmpty != false {
                        MascotMessage(title: "No Books Yet",
                                      message: "Tap Send Books, or share a book to Yomochi from Files, Safari or any other app.")
                            .padding(.vertical, 30)
                    }
                } else {
                    readingCards(kobo, snapshot.summary)
                    libraryCard(kobo, snapshot)
                }
            } else if isAsleep(kobo) {
                MascotMessage(image: "MascotAsleep", title: "\(name(kobo)) Is Asleep",
                              message: finder.mailbox(for: kobo) == nil
                                  ? "Wake it up and turn on Wi‑Fi to send books and see your reading."
                                  : "You can send books now. It collects them when it wakes up.",
                              size: 150)
                    .padding(.vertical, 30)
            } else if case let .failed(error) = store.problems[kobo.id] {
                message("Couldn’t Load Books", error, button: "Try Again") { Task { await reload() } }
            } else {
                ProgressView()
                    .controlSize(.large)
                    .padding(.top, 140)
            }
        }
        .padding(.horizontal, 20)
        .padding(.top, 8)
        .padding(.bottom, 24)
        .animation(.default, value: transfers.items.isEmpty)
        .animation(.default, value: store.waiting[kobo.id])
    }

    private func message(_ title: String, _ text: String, button: String, action: @escaping () -> Void) -> some View {
        VStack(spacing: 18) {
            MascotMessage(title: title, message: text, size: 150)
            Button(button, action: action)
                .buttonStyle(.glass)
        }
        .padding(.vertical, 30)
    }

    /// One tap to switch Kobos: a capsule per Kobo, the selected one filled.
    /// Pills grow to fit their names; the row scrolls only when they don't fit.
    private func koboSwitcher(selected: Kobo) -> some View {
        let row = GlassEffectContainer(spacing: 10) {
            HStack(spacing: 10) {
                ForEach(finder.kobos) { kobo in
                    switcherButton(kobo, selected: kobo.id == selected.id)
                }
            }
        }
        return ViewThatFits(in: .horizontal) {
            row.frame(maxWidth: .infinity, alignment: .leading)
            ScrollView(.horizontal) {
                row.padding(.horizontal, 20)
            }
            .scrollIndicators(.hidden)
            .scrollEdgeEffectHidden(true, for: .horizontal)
            .padding(.horizontal, -20)
        }
    }

    private func switcherButton(_ kobo: Kobo, selected isSelected: Bool) -> some View {
        Button {
            withAnimation(.snappy) { selectedID = kobo.id }
        } label: {
            HStack(spacing: 8) {
                DeviceGlyph(model: model(kobo))
                    .scaleEffect(0.55)
                    .frame(width: 20, height: 22)
                Text(switcherName(kobo))
                    .font(.subheadline.weight(.semibold))
                    .lineLimit(1)
                    .fixedSize()
            }
            .padding(.horizontal, 4)
        }
        .buttonStyle(isSelected ? AnyPrimitiveButtonStyle(.glassProminent) : AnyPrimitiveButtonStyle(.glass))
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    /// The Kobo's name, plus the end of its serial if two share a name.
    private func switcherName(_ kobo: Kobo) -> String {
        let title = name(kobo)
        let clash = finder.kobos.filter { name($0) == title }.count > 1
        if clash, let serial = finder.info[kobo.id]?.serial, !serial.isEmpty {
            return "\(title) \(serial)"
        }
        return title
    }

    @ViewBuilder private func readingCards(_ kobo: Kobo, _ summary: ReadingSummary?) -> some View {
        let client = clients[kobo.id]
        if let summary {
            NavigationLink {
                StatsView(client: client, summary: summary, model: name(kobo))
            } label: {
                StatsStrip(stats: summary.stats)
                    .foregroundStyle(.primary)
                    .card()
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Reading Stats")
            .padding(.bottom, 12)

            if let current = summary.reading.first {
                HomeSectionTitle("Continue Reading")
                NavigationLink {
                    BookDetailView(client: client, book: current)
                } label: {
                    ContinueReadingCard(client: client, book: current)
                }
                .buttonStyle(.plain)
                .contextMenu {
                    Button("Hide from Reading", systemImage: "eye.slash") {
                        Task { await hide(current, on: kobo) }
                    }
                }

                if summary.reading.count > 1 {
                    HomeSectionTitle("Also Reading")
                        .padding(.top, 12)
                    ReadingShelf(client: client, books: Array(summary.reading.dropFirst())) { book in
                        Task { await hide(book, on: kobo) }
                    }
                }
            } else {
                MascotMessage(image: "MascotReading", title: "Nothing in Progress",
                              message: "Send a book and it’ll be waiting on your Kobo.", size: 140)
                    .card()
            }

        }
    }

    private func libraryCard(_ kobo: Kobo, _ snapshot: HomeStore.Snapshot) -> some View {
        let client = clients[kobo.id], books = snapshot.books
        return NavigationLink {
            LibraryView(client: client, model: name(kobo), books: books,
                        delete: { await delete($0, from: kobo) }, reload: { await reload() })
        } label: {
            LibraryCard(client: client, covers: libraryCovers(snapshot.summary), count: books.count,
                        notImported: books.filter { $0.inLibrary == false }.count)
        }
        .buttonStyle(.plain)
        .padding(.top, snapshot.summary == nil ? 0 : 12)
    }

    /// Covers for the library card: recently read first.
    private func libraryCovers(_ summary: ReadingSummary?) -> [ReadingBook] {
        guard let summary else { return [] }
        var seen = Set<String>()
        return (summary.reading + summary.finished + summary.byTime)
            .filter { $0.cover && seen.insert($0.id).inserted }
    }

    /// Battery, free space and PIN, each with an SF Symbol so it's clear
    /// what the numbers mean.
    @ViewBuilder private var statusLine: some View {
        if let kobo = selected, let info = finder.info[kobo.id], !finder.unreachable.contains(kobo.id) {
            HStack(spacing: 14) {
                if let battery = info.battery {
                    Label("\(battery.level)%", systemImage: batterySymbol(battery))
                        .accessibilityLabel("Battery \(battery.level)%\(battery.charging ? ", charging" : "")")
                }
                Label("\(ByteCountFormatter.string(fromByteCount: info.free, countStyle: .file)) free",
                      systemImage: "internaldrive")
                if info.locked == true {
                    Label("PIN", systemImage: "lock.fill")
                }
            }
            .labelStyle(StatusLabelStyle())
            .font(.footnote)
            .foregroundStyle(.secondary)
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            Text(plainSubtitle)
                .font(.footnote)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    /// The same as text, for the collapsed title and VoiceOver.
    private var plainSubtitle: String {
        guard let kobo = selected else { return "" }
        if kobo.linkOnly { return "Not on this Wi‑Fi" }
        if isAsleep(kobo) {
            guard let updated = store.snapshots[kobo.id]?.updated else { return "Asleep" }
            return "Asleep · Updated \(updated.formatted(.relative(presentation: .named)))"
        }
        guard let info = finder.info[kobo.id] else { return "Connecting…" }
        var parts: [String] = []
        if let battery = info.battery { parts.append("\(battery.level)%") }
        parts.append("\(ByteCountFormatter.string(fromByteCount: info.free, countStyle: .file)) free")
        return parts.joined(separator: " · ")
    }

    private func batterySymbol(_ battery: KoboInfo.Battery) -> String {
        if battery.charging { return "battery.100percent.bolt" }
        switch battery.level {
        case 88...: return "battery.100percent"
        case 63...: return "battery.75percent"
        case 38...: return "battery.50percent"
        case 13...: return "battery.25percent"
        default: return "battery.0percent"
        }
    }

    @ViewBuilder private var searchingView: some View {
        if finder.permissionDenied {
            VStack(spacing: 20) {
                MascotMessage(title: "Local Network Access Is Off",
                              message: "Yomochi needs Local Network access to find your Kobo.")
                Button("Open Settings") {
                    openURL(URL(string: UIApplication.openSettingsURLString)!)
                }
                .buttonStyle(.glass)
                privacyLink
            }
        } else {
            VStack(spacing: 28) {
                MascotMessage(image: "MascotReading", title: "Looking for Your Kobo",
                              message: "Make sure it’s awake and on the same Wi‑Fi as this iPhone.",
                              size: 200, bounce: true)
                VStack(spacing: 14) {
                    Link("Install Yomochi on a Kobo", destination: URL(string: "https://yomochi.seastack.mv/install")!)
                        .buttonStyle(.glassProminent)
                    Button("Add by Link Code…") { addingKobo = true }
                        .buttonStyle(.glass)
                    Button("Try a Sample Kobo") { selectedID = finder.addSample().id }
                        .buttonStyle(.glass)
                }
                .controlSize(.large)
                privacyLink
            }
        }
    }

    private var privacyLink: some View {
        Link("Privacy Policy", destination: .privacyPolicy).font(.footnote)
    }

    // MARK: Actions

    private func add(_ link: LinkCode, name: String) {
        selectedID = finder.add(link, name: name).id
    }

    /// Follows what's in the Kobo's mailbox while it's on screen.
    private func watchMailbox(_ kobo: Kobo) async {
        while !Task.isCancelled {
            await checkMailbox(kobo)
            repeat {
                // An awake Kobo is probably collecting them right now.
                try? await Task.sleep(for: .seconds(isAsleep(kobo) || kobo.linkOnly ? 20 : 4))
            } while !Task.isCancelled && store.waiting[kobo.id]?.isEmpty != false
        }
    }

    /// Looks at what's still waiting; books that were collected are in the library now.
    private func checkMailbox(_ kobo: Kobo) async {
        if let mailbox = finder.mailbox(for: kobo), await store.loadWaiting(mailbox, for: kobo.id), !isAsleep(kobo) {
            await loadBooks(afterChange: true)
        }
    }

    private func reload() async {
        await finder.refreshAll()
        await loadBooks()
        if let selected { await checkMailbox(selected) }
    }

    private func loadBooks(afterChange: Bool = false) async {
        guard let kobo = selected, let client = await finder.client(for: kobo) else { return }
        clients[kobo.id] = client
        guard !isAsleep(kobo) else { return }
        await store.load(client, afterChange: afterChange)
        // An error means its software doesn't have it yet, or it needs the PIN.
        if let remote = try? await client.remote() { finder.updateLink(remote.link, for: kobo) }
        if store.problems[kobo.id] == .needsPIN, !showSettings { pinPrompt = kobo }
    }

    /// Checks a PIN against the Kobo; on success remembers it, reloads, and
    /// resumes a send that was waiting for it. Returns an error message.
    private func unlock(_ kobo: Kobo, with pin: String) async -> String? {
        guard var client = await finder.client(for: kobo) else { return "Couldn’t reach this Kobo." }
        client.pin = pin
        do {
            _ = try await client.books()
        } catch {
            return (error as? KoboError)?.needsPIN == true ? "That PIN isn’t right." : error.localizedDescription
        }
        PINStore.save(pin, for: kobo.id)
        await loadBooks()
        if !pendingFiles.isEmpty {
            let files = pendingFiles
            pendingFiles = []
            send(files)
        }
        return nil
    }

    /// Sends files to the selected Kobo. If it can't be reached, they go to its
    /// mailbox, or wait here until it wakes up when it doesn't have one.
    private func send(_ files: [URL]) {
        guard let kobo = selected, !files.isEmpty else { return }
        withAnimation { transfers.prepare(files) }
        sending = Task {
            if let mailbox = await finder.mailboxIfAway(kobo) {
                await transfers.send(files, to: mailbox, of: kobo.id, securityScoped: true)
                if Task.isCancelled { return }
                await store.loadWaiting(mailbox, for: kobo.id)
                if transfers.failures.isEmpty { withAnimation { transfers.clear() } }
                return
            }
            guard await finder.waitUntilAwake(kobo), let client = await finder.client(for: kobo) else { return }
            await transfers.send(files, to: client, securityScoped: true)
            if Task.isCancelled { return }
            if transfers.needsPIN {
                transfers.clear()
                pendingFiles = files
                pinPrompt = kobo
                return
            }
            await store.load(client, afterChange: true)
            await finder.refresh(kobo)

            // A successful send is confirmed briefly, then gets out of the way.
            // Failures, and books to import by hand, stay until dismissed.
            guard transfers.failures.isEmpty, transfers.importing != .unavailable else { return }
            try? await Task.sleep(for: .seconds(3))
            if !Task.isCancelled { withAnimation { transfers.clear() } }
        }
    }

    private func cancelSending() {
        sending?.cancel()
        withAnimation { transfers.clear() }
    }

    /// Hides a book from the reading lists on this Kobo (it isn't deleted;
    /// bring it back in Settings).
    private func hide(_ book: ReadingBook, on kobo: Kobo) async {
        guard let client = await finder.client(for: kobo) else { return }
        do {
            // From the Kobo itself, so a hide made elsewhere isn't undone.
            let hidden = try await client.settings().hidden ?? []
            try await client.setHidden(hidden + [book.id])
            withAnimation { store.hide(book, on: kobo.id) }
            await store.load(client, afterChange: true)
        } catch {
            alert = isAsleep(kobo) ? "\(name(kobo)) is asleep. Wake it up to hide books." : error.localizedDescription
        }
    }

    private func delete(_ book: Book, from kobo: Kobo) async {
        guard let client = await finder.client(for: kobo) else { return }
        do {
            try await client.delete(book.name)
            withAnimation { store.remove(book, on: kobo.id) }
            _ = await client.rescan()
            await store.load(client, afterChange: true)
            await finder.refresh(kobo)
        } catch {
            alert = "Couldn’t delete “\(book.displayTitle)”. \(error.localizedDescription)"
        }
    }
}

/// Lets a button switch between two primitive styles (glass and glassProminent).
struct AnyPrimitiveButtonStyle: PrimitiveButtonStyle {
    private let make: (Configuration) -> AnyView

    init<S: PrimitiveButtonStyle>(_ style: S) {
        make = { AnyView(style.makeBody(configuration: $0)) }
    }

    func makeBody(configuration: Configuration) -> some View { make(configuration) }
}

/// Icon and text close together, for the status line.
struct StatusLabelStyle: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 4) {
            configuration.icon
            configuration.title
        }
    }
}
