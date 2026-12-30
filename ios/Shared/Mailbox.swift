import CryptoKit
import Foundation

/// A Kobo's link code: what's needed to send it books from anywhere.
/// The protocol is in docs/remote.md.
struct LinkCode: Hashable {
    private static let alphabet = Array("0123456789ABCDEFGHJKMNPQRSTVWXYZ")

    /// Normalized, as used for keys.
    let value: String

    /// Nil if it isn't a link code, or has a typo.
    init?(_ text: String) {
        let code = Self.characters(in: text)
        guard code.count == 20, code.allSatisfy(Self.alphabet.contains) else { return nil }
        let sum = Array(SHA256.hash(data: Data(String(code.dropLast()).utf8)))
        guard code.last == Self.alphabet[Int(sum[0] & 31)] else { return nil }
        value = String(code)
    }

    /// Letters and digits, with lookalikes replaced.
    static func characters(in text: String) -> [Character] {
        text.uppercased().filter { $0.isASCII && ($0.isLetter || $0.isNumber) }.map {
            switch $0 {
            case "O": "0"
            case "I", "L": "1"
            default: $0
            }
        }
    }

    /// Groups of four: "ABCD-EFGH-…".
    static func format(_ text: String) -> String {
        let all = characters(in: text).prefix(20)
        return stride(from: 0, to: all.count, by: 4).map { String(all.dropFirst($0).prefix(4)) }.joined(separator: "-")
    }

    var formatted: String { Self.format(value) }

    private var secret: SymmetricKey { SymmetricKey(data: Data(value.utf8)) }

    private func derive(_ info: String) -> SymmetricKey {
        HKDF<SHA256>.deriveKey(inputKeyMaterial: secret, info: Data(info.utf8), outputByteCount: 32)
    }

    var token: String {
        derive("yomochi/1 token").withUnsafeBytes { Data($0) }.base64EncodedString()
            .replacing("+", with: "-").replacing("/", with: "_").replacing("=", with: "")
    }

    var box: String {
        derive("yomochi/1 token").withUnsafeBytes { SHA256.hash(data: $0) }.prefix(16)
            .map { String(format: "%02x", $0) }.joined()
    }

    var key: SymmetricKey { derive("yomochi/1 key") }
}

/// Encrypts books and leaves them for a Kobo to collect.
struct Mailbox {
    let code: LinkCode
    var server = URL(string: "https://yomochi-relay.seastack.mv")!

    static let largestBook = 95_000_000

    private static let session: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 30
        return URLSession(configuration: config)
    }()

    struct Item: Decodable {
        let id: String
    }

    /// Books the Kobo hasn't collected yet.
    func waiting() async throws -> [Item] {
        struct Response: Decodable { let items: [Item] }
        let (data, response) = try await Self.session.data(for: request("GET"))
        try KoboClient.check(data, response)
        return try JSONDecoder().decode(Response.self, from: data).items
    }

    /// Encrypts and uploads a book. Returns its ID in the mailbox.
    func send(_ file: URL, as name: String, progress: @escaping @Sendable (Double) -> Void) async throws -> String {
        let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
        guard size <= Self.largestBook else {
            throw KoboError(message: "Books sent from anywhere can be up to 95 MB. Send this one at home, over Wi‑Fi.")
        }
        let encrypted = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: encrypted) }
        let key = code.key
        try await Task.detached { try Self.encrypt(file, as: name, key: key, to: encrypted) }.value

        let id = (0..<16).map { _ in String(format: "%02x", UInt8.random(in: 0...255)) }.joined()
        let (data, response) = try await Self.session.upload(
            for: request("PUT", id), fromFile: encrypted, delegate: UploadProgress(onProgress: progress))
        try KoboClient.check(data, response)
        return id
    }

    private func request(_ method: String, _ item: String? = nil) -> URLRequest {
        var url = server.appending(path: "v1/box/\(code.box)")
        if let item { url.append(path: item) }
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.setValue("Bearer \(code.token)", forHTTPHeaderField: "Authorization")
        return request
    }

    private static let chunk = 1 << 20

    static func encrypt(_ file: URL, as name: String, key: SymmetricKey, to destination: URL) throws {
        let input = try FileHandle(forReadingFrom: file)
        defer { try? input.close() }
        try Data().write(to: destination, options: .completeFileProtectionUnlessOpen)
        let output = try FileHandle(forWritingTo: destination)
        defer { try? output.close() }

        let salt = Data((0..<16).map { _ in UInt8.random(in: 0...255) })
        try output.write(contentsOf: Data("YOM1".utf8) + salt)
        let fileKey = HKDF<SHA256>.deriveKey(inputKeyMaterial: key, salt: salt, info: Data("yomochi/1 file".utf8), outputByteCount: 32)

        let head = try JSONEncoder().encode(["name": name])
        var pending = Data([UInt8(head.count >> 8), UInt8(head.count & 255)]) + head
        var index: UInt32 = 0
        while true {
            try autoreleasepool {
                // One byte more than a chunk tells whether this is the last.
                while pending.count <= chunk, let more = try input.read(upToCount: chunk + 1 - pending.count), !more.isEmpty {
                    pending.append(more)
                }
            }
            let last = pending.count <= chunk
            var nonce = Data(count: 7)
            withUnsafeBytes(of: index.bigEndian) { nonce.append(contentsOf: $0) }
            nonce.append(last ? 1 : 0)
            let sealed = try AES.GCM.seal(pending.prefix(chunk), using: fileKey, nonce: .init(data: nonce))
            try output.write(contentsOf: sealed.ciphertext + sealed.tag)
            if last { return }
            pending = Data(pending.dropFirst(chunk))
            index += 1
        }
    }
}

/// Books sent from anywhere that a Kobo hasn't collected, by name: the
/// mailbox itself doesn't know what they're called.
enum SentBooks {
    struct Book: Codable, Hashable, Identifiable {
        let id: String
        let name: String
    }

    private static func key(_ koboID: Kobo.ID) -> String { "sent:" + koboID }

    static func load(_ koboID: Kobo.ID) -> [Book] {
        UserDefaults.yomochi.data(forKey: key(koboID)).flatMap { try? JSONDecoder().decode([Book].self, from: $0) } ?? []
    }

    static func save(_ books: [Book], for koboID: Kobo.ID) {
        UserDefaults.yomochi.set(books.isEmpty ? nil : try? JSONEncoder().encode(books), forKey: key(koboID))
    }

    static func add(_ book: Book, for koboID: Kobo.ID) { save(load(koboID) + [book], for: koboID) }
}
