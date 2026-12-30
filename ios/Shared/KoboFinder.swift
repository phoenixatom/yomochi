import Foundation
import Network

/// Browses the local network for Kobos advertising `_yomochi._tcp` and keeps
/// their details (battery, storage…) up to date. Remembers Kobos it has seen,
/// so they're there right away next time, before Bonjour finds them again.
@MainActor
final class KoboFinder: ObservableObject {
    @Published private(set) var kobos: [Kobo] = []
    @Published private(set) var info: [Kobo.ID: KoboInfo] = [:]
    /// Kobos that are advertised but didn't answer, e.g. asleep.
    @Published private(set) var unreachable: Set<Kobo.ID> = []
    @Published private(set) var permissionDenied = false

    private var browser: NWBrowser?
    private var resolved: [Kobo.ID: URL] = [:]
    private var refreshes: [Kobo.ID: Task<Void, Never>] = [:]

    private struct Known: Codable {
        let id: String
        let model: String
        let address: URL?
        let info: KoboInfo?
        var linkOnly: Bool?
    }

    private static let knownKey = "knownKobos"

    init() {
        let known = UserDefaults.yomochi.data(forKey: Self.knownKey)
            .flatMap { try? JSONDecoder().decode([Known].self, from: $0) } ?? []
        kobos = known.map {
            Kobo(id: $0.id, model: $0.model,
                 endpoint: .service(name: $0.id, type: "_yomochi._tcp", domain: "local.", interface: nil),
                 address: $0.address, linkOnly: $0.linkOnly == true)
        }
        info = known.reduce(into: [:]) { $0[$1.id] = $1.info }
    }

    private func remember() {
        let known = kobos.map { Known(id: $0.id, model: $0.model, address: $0.address, info: info[$0.id], linkOnly: $0.linkOnly ? true : nil) }
        UserDefaults.yomochi.set(try? JSONEncoder().encode(known), forKey: Self.knownKey)
    }

    /// Forgets a Kobo that's no longer around. It comes back if it's found again.
    func forget(_ kobo: Kobo) {
        kobos.removeAll { $0.id == kobo.id }
        info[kobo.id] = nil
        unreachable.remove(kobo.id)
        resolved[kobo.id] = nil
        PINStore.save(String?.none, for: kobo.id)
        PINStore.save(LinkCode?.none, for: kobo.id)
        SentBooks.save([], for: kobo.id)
        remember()
    }

    /// Adds a Kobo by its link code. Returns the one that already has it, if any.
    @discardableResult func add(_ link: LinkCode, name: String) -> Kobo {
        if let existing = kobos.first(where: { PINStore.link(for: $0.id) == link }) { return existing }
        let id = "link:" + link.box
        PINStore.save(link, for: id)
        insert(Kobo(id: id, model: name, endpoint: .service(name: id, type: "_yomochi._tcp", domain: "local.", interface: nil),
                    address: nil, linkOnly: true))
        return kobos.first { $0.id == id }!
    }

    func addSample() -> Kobo {
        let sample = Kobo(id: SampleKobo.id, model: SampleKobo.id,
                          endpoint: .service(name: SampleKobo.id, type: "_yomochi._tcp", domain: "local.", interface: nil),
                          address: SampleKobo.address)
        if !kobos.contains(where: \.isSample) { insert(sample) }
        Task { await refresh(sample) }
        return sample
    }

    private func insert(_ kobo: Kobo) {
        kobos = (kobos + [kobo]).sorted { $0.id.localizedStandardCompare($1.id) == .orderedAscending }
        remember()
    }

    /// Keeps a Kobo's link code up to date with the Kobo itself, and replaces
    /// an entry that was added by that code.
    func updateLink(_ link: LinkCode?, for kobo: Kobo) {
        if PINStore.link(for: kobo.id) != link { PINStore.save(link, for: kobo.id) }
        guard let link, let other = kobos.first(where: { $0.linkOnly && $0.id == "link:" + link.box }) else { return }
        SentBooks.save(SentBooks.load(kobo.id) + SentBooks.load(other.id), for: kobo.id)
        forget(other)
    }

    /// The Kobo's mailbox, if it can be sent books from anywhere.
    func mailbox(for kobo: Kobo) -> Mailbox? { PINStore.link(for: kobo.id).map { Mailbox(code: $0) } }

    /// The mailbox, if that's the way to reach the Kobo now: it's asleep, or
    /// it isn't on this Wi‑Fi.
    func mailboxIfAway(_ kobo: Kobo) async -> Mailbox? {
        guard let mailbox = mailbox(for: kobo) else { return nil }
        if kobo.linkOnly { return mailbox }
        await refresh(kobo)
        return unreachable.contains(kobo.id) ? mailbox : nil
    }

    func start() {
        guard browser == nil else { return }
        let browser = NWBrowser(for: .bonjourWithTXTRecord(type: "_yomochi._tcp", domain: nil), using: .tcp)
        browser.stateUpdateHandler = { [weak self] state in
            Task { @MainActor in self?.handle(state) }
        }
        browser.browseResultsChangedHandler = { [weak self] results, _ in
            Task { @MainActor in self?.update(results) }
        }
        browser.start(queue: .main)
        self.browser = browser
        // Kobos we know: try them where they were last time.
        for kobo in kobos { Task { await refresh(kobo) } }
    }

    /// While the app is open, notices sleeping Kobos waking up.
    func watchSleeping() async {
        while !Task.isCancelled {
            try? await Task.sleep(for: .seconds(3))
            await withTaskGroup(of: Void.self) { group in
                for kobo in kobos where unreachable.contains(kobo.id) {
                    group.addTask { await self.refresh(kobo) }
                }
            }
        }
    }

    /// Returns once the Kobo answers; false if the task was cancelled first.
    func waitUntilAwake(_ kobo: Kobo) async -> Bool {
        while !Task.isCancelled {
            await refresh(kobo)
            if !unreachable.contains(kobo.id) { return true }
            try? await Task.sleep(for: .seconds(2))
        }
        return false
    }

    /// The name set in Settings, or the model.
    func name(of kobo: Kobo) -> String {
        if let n = info[kobo.id]?.displayName, !n.isEmpty { return n }
        return info[kobo.id]?.model ?? kobo.model
    }

    func client(for kobo: Kobo) async -> KoboClient? {
        if kobo.linkOnly { return nil }
        return await url(for: kobo).map { KoboClient(koboID: kobo.id, base: $0, pin: PINStore.pin(for: kobo.id)) }
    }

    /// Asks a Kobo for its details. Calls while one is running share it.
    func refresh(_ kobo: Kobo) async {
        if kobo.linkOnly { return }
        if let running = refreshes[kobo.id] { return await running.value }
        let task = Task { await fetchInfo(kobo) }
        refreshes[kobo.id] = task
        await task.value
        refreshes[kobo.id] = nil
    }

    private func fetchInfo(_ kobo: Kobo) async {
        // Its address may have changed since the caller got hold of it.
        let kobo = kobos.first { $0.id == kobo.id } ?? kobo
        do {
            guard let client = await client(for: kobo) else { throw URLError(.cannotFindHost) }
            let new = try await client.info()
            // A remembered address can belong to another Kobo by now.
            guard new.name.replacing(".", with: "-") == kobo.id else { throw URLError(.cannotFindHost) }
            guard kobos.contains(where: { $0.id == kobo.id }) else { return } // forgotten meanwhile
            if info[kobo.id] != new {
                info[kobo.id] = new
                remember()
            }
            if unreachable.contains(kobo.id) { unreachable.remove(kobo.id) }
        } catch {
            resolved[kobo.id] = nil
            if !unreachable.contains(kobo.id) { unreachable.insert(kobo.id) }
        }
    }

    func refreshAll() async {
        await withTaskGroup(of: Void.self) { group in
            for kobo in kobos {
                group.addTask { await self.refresh(kobo) }
            }
        }
    }

    private func handle(_ state: NWBrowser.State) {
        switch state {
        case .ready:
            permissionDenied = false
        case .waiting(let error):
            // kDNSServiceErr_PolicyDenied: Local Network access was declined.
            if case .dns(let code) = error, code == -65570 {
                permissionDenied = true
            }
        case .failed:
            browser?.cancel()
            browser = nil
            Task {
                try? await Task.sleep(for: .seconds(2))
                start()
            }
        default:
            break
        }
    }

    private func update(_ results: Set<NWBrowser.Result>) {
        let previous = Dictionary(uniqueKeysWithValues: kobos.map { ($0.id, $0) })
        let found = results.compactMap { result -> Kobo? in
            guard case let .service(name, _, _, _) = result.endpoint else { return nil }
            var model = name
            var address: URL?
            if case let .bonjour(txt) = result.metadata {
                if let m = txt["model"], !m.isEmpty { model = m }
                if let ip = txt["ip"], let port = txt["port"] {
                    address = URL(string: "http://\(ip):\(port)")
                }
            }
            return Kobo(id: name, model: model, endpoint: result.endpoint, address: address)
        }
        // Known Kobos stay when they're not announced: they're usually asleep.
        let foundIDs = Set(found.map(\.id))
        let merged = (found + kobos.filter { !foundIDs.contains($0.id) })
            .sorted { $0.id.localizedStandardCompare($1.id) == .orderedAscending }
        if merged != kobos {
            kobos = merged
            remember()
        }

        for kobo in found where previous[kobo.id]?.address != kobo.address || unreachable.contains(kobo.id) {
            Task { await refresh(kobo) }
        }
    }

    private func url(for kobo: Kobo) async -> URL? {
        if let address = kobo.address { return address }
        if let url = resolved[kobo.id] { return url }
        let url = await Self.resolve(kobo.endpoint)
        resolved[kobo.id] = url
        return url
    }

    /// Resolves a Bonjour service to an IPv4 URL by briefly connecting to it.
    private static func resolve(_ endpoint: NWEndpoint) async -> URL? {
        await withCheckedContinuation { continuation in
            let connection = NWConnection(to: endpoint, using: .tcp)
            let once = Once()
            let finish: @Sendable (URL?) -> Void = { url in
                once.run {
                    continuation.resume(returning: url)
                    connection.cancel()
                }
            }
            connection.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    if case let .hostPort(host, port)? = connection.currentPath?.remoteEndpoint,
                       case let .ipv4(address) = host {
                        finish(URL(string: "http://\(address):\(port.rawValue)"))
                    } else {
                        finish(nil)
                    }
                case .failed, .cancelled:
                    finish(nil)
                default:
                    break
                }
            }
            connection.start(queue: .global())
            DispatchQueue.global().asyncAfter(deadline: .now() + 5) { finish(nil) }
        }
    }
}

private final class Once: @unchecked Sendable {
    private let lock = NSLock()
    private var done = false

    func run(_ body: () -> Void) {
        lock.lock()
        defer { lock.unlock() }
        guard !done else { return }
        done = true
        body()
    }
}
