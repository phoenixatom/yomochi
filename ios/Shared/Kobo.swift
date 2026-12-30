import Foundation
import Network
import UniformTypeIdentifiers

/// A Kobo running the Yomochi agent, found on the local network via Bonjour.
struct Kobo: Identifiable, Hashable {
    /// Bonjour service name, e.g. "Libra Colour 1A2B". Unique per device.
    let id: String
    let model: String
    let endpoint: NWEndpoint
    /// Address advertised in the TXT record, if any.
    let address: URL?
    /// Added with a link code and never seen on this Wi‑Fi: it can be sent
    /// books, but not looked at.
    var linkOnly = false

    var isSample: Bool { id == SampleKobo.id }
}

struct KoboInfo: Codable, Hashable {
    struct Battery: Codable, Hashable {
        let level: Int
        let charging: Bool
    }

    let name: String
    let model: String
    let serial: String
    let firmware: String
    let battery: Battery?
    let free: Int64
    let total: Int64
    let books: Int
    /// Whether this Kobo requires a PIN (nil from older agents).
    let locked: Bool?
    /// What to call it: the name set in Settings, or the model.
    let displayName: String?
}

/// Per-Kobo settings, stored on the Kobo itself.
struct KoboSettings: Codable, Hashable {
    /// Custom name; empty means automatic.
    var name: String?
    /// Library IDs hidden from the app's reading lists.
    var hidden: [String]?
    var kepub: Bool
    var metadata: Bool
    var cleanNames: Bool
    /// Where to look up book details, in order.
    var providers: [DetailsProvider]
    /// Whether keys are stored on the Kobo; the keys themselves are never sent back.
    var googleApiKeySet: Bool
    var hardcoverTokenSet: Bool

    /// Only the editable fields are sent back. The hidden list changes through
    /// `setHidden`, so a stale copy here can never undo a hide or unhide.
    private enum EncodedKeys: String, CodingKey { case name, kepub, metadata, cleanNames, providers }

    func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: EncodedKeys.self)
        try c.encode(name ?? "", forKey: .name)
        try c.encode(kepub, forKey: .kepub)
        try c.encode(metadata, forKey: .metadata)
        try c.encode(cleanNames, forKey: .cleanNames)
        try c.encode(providers, forKey: .providers)
    }
}

struct DetailsProvider: Codable, Hashable, Identifiable {
    let id: String
    var enabled: Bool

    var name: String {
        switch id {
        case "apple": "Apple Books"
        case "openlibrary": "Open Library"
        case "google": "Google Books"
        case "hardcover": "Hardcover"
        default: id
        }
    }
}

/// What the Kobo did with an uploaded book.
struct UploadResult: Decodable {
    let name: String
    let skipped: Bool?
    let converted: Bool?
    let metadata: String?
}

struct Book: Codable, Hashable {
    /// Path relative to the Kobo's storage, e.g. "Books/Dune.epub".
    let name: String
    let size: Int64
    let mtime: TimeInterval
    /// From the Kobo's library database, when available.
    let title: String?
    let author: String?
    /// False when the file is on the Kobo but not in its library yet; nil if unknown.
    let inLibrary: Bool?
    let progress: Int?
    /// The Kobo's library ID, for details and cover.
    let id: String?
    /// Whether the Kobo has a cover for it (nil from older agents).
    let cover: Bool?

    var listID: String { name }
    var date: Date { Date(timeIntervalSince1970: mtime) }
    var displayTitle: String { title.flatMap { $0.isEmpty ? nil : $0 } ?? BookName.title(name) }
}

/// How a book's file name is shown: "Dune.kepub.epub" → "Dune", "KEPUB".
enum BookName {
    /// `name` may be a path like "Books/Dune.epub"; only the file name is shown.
    static func title(_ name: String) -> String {
        let file = (name as NSString).lastPathComponent
        if file.lowercased().hasSuffix(".kepub.epub") { return String(file.dropLast(11)) }
        return (file as NSString).deletingPathExtension
    }

    /// Shown after sending when the Kobo couldn't import by itself.
    static let importHint = "On your Kobo, open the menu and tap Import new books to add them to your library."

    /// What the Kobo can open, for the file picker.
    static let types: [UTType] = [.epub, .pdf, .plainText, .html, .rtf, .jpeg, .png, .gif, .bmp, .tiff]
        + ["mobi", "cbz", "cbr"].compactMap { UTType(filenameExtension: $0) }

    static func format(_ name: String) -> String {
        name.lowercased().hasSuffix(".kepub.epub") ? "KEPUB" : (name as NSString).pathExtension.uppercased()
    }
}

struct KoboError: LocalizedError {
    let message: String
    /// The Kobo has a PIN and the one sent was missing or wrong.
    var needsPIN = false
    var errorDescription: String? { message }
}

/// Talks to the agent's HTTP API.
struct KoboClient {
    let koboID: Kobo.ID
    let base: URL
    /// Sent with every request when the Kobo has a PIN.
    var pin: String?

    private static let session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 12
        config.protocolClasses = [SampleKobo.self] + (config.protocolClasses ?? [])
        return URLSession(configuration: config)
    }()

    /// Also how we tell whether the Kobo is awake, so it doesn't wait long.
    func info() async throws -> KoboInfo {
        try await get("api/info", timeout: 5)
    }

    func books() async throws -> [Book] {
        struct Response: Decodable { let books: [Book] }
        let response: Response = try await get("api/books")
        return response.books
    }

    /// Uploads a file. The Kobo may convert and rename it, per its settings.
    func upload(_ file: URL, as name: String, progress: @escaping @Sendable (Double) -> Void) async throws -> UploadResult {
        var request = request(bookURL(name), method: "PUT")
        // Converting and looking up metadata happens before the Kobo answers.
        request.timeoutInterval = 120
        let (data, response) = try await Self.session.upload(
            for: request, fromFile: file, delegate: UploadProgress(onProgress: progress))
        try check(data, response)
        return try JSONDecoder().decode(UploadResult.self, from: data)
    }

    func delete(_ name: String) async throws {
        let (data, response) = try await Self.session.data(for: request(bookURL(name), method: "DELETE"))
        try check(data, response)
    }

    enum ImportResult { case finished, started, unavailable }

    /// Asks the Kobo to import new books, and waits for it to finish if the
    /// Kobo can tell.
    func rescan() async -> ImportResult {
        struct Response: Decodable { let ok: Bool; let done: Bool? }
        var request = request(base.appending(path: "api/rescan"), method: "POST")
        request.timeoutInterval = 40
        guard let (data, _) = try? await Self.session.data(for: request),
              let response = try? JSONDecoder().decode(Response.self, from: data), response.ok
        else { return .unavailable }
        return response.done == true ? .finished : .started
    }

    func reading() async throws -> ReadingSummary {
        try await get("api/reading")
    }

    func book(_ id: String) async throws -> BookDetail {
        var components = URLComponents(url: base.appending(path: "api/book"), resolvingAgainstBaseURL: false)!
        components.queryItems = [URLQueryItem(name: "id", value: id)]
        let (data, response) = try await Self.session.data(for: request(components.url!, method: "GET"))
        try check(data, response)
        return try JSONDecoder().decode(BookDetail.self, from: data)
    }

    func coverData(_ id: String, small: Bool) async throws -> Data {
        var components = URLComponents(url: base.appending(path: "api/cover"), resolvingAgainstBaseURL: false)!
        components.queryItems = [URLQueryItem(name: "id", value: id)]
        if small { components.queryItems?.append(URLQueryItem(name: "size", value: "small")) }
        let (data, response) = try await Self.session.data(for: request(components.url!, method: "GET"))
        try check(data, response)
        return data
    }

    func settings() async throws -> KoboSettings {
        struct Response: Decodable { let settings: KoboSettings }
        let response: Response = try await get("api/settings")
        return response.settings
    }

    func save(_ settings: KoboSettings) async throws {
        try await send("api/settings", method: "PUT", body: settings)
    }

    /// Replaces the list of books hidden from the reading lists.
    func setHidden(_ ids: [String]) async throws {
        try await send("api/settings", method: "PUT", body: ["hidden": ids])
    }

    /// Stores (or with "" removes) a secret setting: "googleApiKey" or "hardcoverToken".
    func setSecret(_ field: String, to value: String) async throws {
        try await send("api/settings", method: "PUT", body: [field: value])
    }

    /// Sets or changes the PIN. Requests must already carry the current PIN, if any.
    func setPIN(_ newPIN: String) async throws {
        try await send("api/pin", method: "PUT", body: ["pin": newPIN])
    }

    func removePIN() async throws {
        let (data, response) = try await Self.session.data(for: request(base.appending(path: "api/pin"), method: "DELETE"))
        try check(data, response)
    }

    /// Sending from anywhere, as the Kobo has it.
    struct Remote: Decodable {
        let on: Bool
        let code: String?

        var link: LinkCode? { on ? code.flatMap { LinkCode($0) } : nil }
    }

    /// Throws if the Kobo's software is too old to know.
    func remote() async throws -> Remote { try await get("api/remote") }

    func setRemote(on: Bool) async throws -> Remote {
        let (data, response) = try await Self.session.data(
            for: request(base.appending(path: "api/remote"), method: on ? "PUT" : "DELETE"))
        try check(data, response)
        return try JSONDecoder().decode(Remote.self, from: data)
    }

    private func get<T: Decodable>(_ path: String, timeout: TimeInterval? = nil) async throws -> T {
        var request = request(base.appending(path: path), method: "GET")
        if let timeout { request.timeoutInterval = timeout }
        let (data, response) = try await Self.session.data(for: request)
        try check(data, response)
        return try JSONDecoder().decode(T.self, from: data)
    }

    private func send(_ path: String, method: String, body: some Encodable) async throws {
        var request = request(base.appending(path: path), method: method)
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONEncoder().encode(body)
        let (data, response) = try await Self.session.data(for: request)
        try check(data, response)
    }

    private func request(_ url: URL, method: String) -> URLRequest {
        var request = URLRequest(url: url)
        request.httpMethod = method
        if let pin { request.setValue(pin, forHTTPHeaderField: "X-Yomochi-PIN") }
        return request
    }

    private func bookURL(_ name: String) -> URL {
        var allowed = CharacterSet.urlPathAllowed
        allowed.remove("/")
        let encoded = name.addingPercentEncoding(withAllowedCharacters: allowed) ?? name
        return URL(string: base.absoluteString + "/api/books/" + encoded)!
    }

    private func check(_ data: Data, _ response: URLResponse) throws { try Self.check(data, response) }

    static func check(_ data: Data, _ response: URLResponse) throws {
        guard let http = response as? HTTPURLResponse, http.statusCode >= 300 else { return }
        struct Failure: Decodable { let error: String }
        let message = (try? JSONDecoder().decode(Failure.self, from: data))?.error
        throw KoboError(message: message ?? "The Kobo returned an error (\(http.statusCode)).",
                        needsPIN: http.statusCode == 401)
    }
}

final class UploadProgress: NSObject, URLSessionTaskDelegate {
    let onProgress: @Sendable (Double) -> Void

    init(onProgress: @escaping @Sendable (Double) -> Void) {
        self.onProgress = onProgress
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didSendBodyData bytesSent: Int64,
                    totalBytesSent: Int64, totalBytesExpectedToSend: Int64) {
        if totalBytesExpectedToSend > 0 {
            onProgress(Double(totalBytesSent) / Double(totalBytesExpectedToSend))
        }
    }
}
