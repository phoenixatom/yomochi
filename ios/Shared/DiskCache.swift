import CryptoKit
import Foundation

/// Remembers what a Kobo last said, so the app has something to show right
/// away and while the Kobo sleeps. Lives in Caches: iOS may clear it.
enum DiskCache {
    private static let root = URL.cachesDirectory.appending(path: "Kobos")

    static func data(_ key: String, for koboID: String) -> Data? {
        try? Data(contentsOf: file(key, koboID))
    }

    static func save(_ data: Data, _ key: String, for koboID: String) {
        try? FileManager.default.createDirectory(at: folder(koboID), withIntermediateDirectories: true)
        try? data.write(to: file(key, koboID), options: .atomic)
    }

    static func value<T: Decodable>(_ key: String, for koboID: String) -> T? {
        data(key, for: koboID).flatMap { try? JSONDecoder().decode(T.self, from: $0) }
    }

    static func save(_ value: some Encodable, _ key: String, for koboID: String) {
        if let data = try? JSONEncoder().encode(value) { save(data, key, for: koboID) }
    }

    /// When the entry was saved.
    static func date(_ key: String, for koboID: String) -> Date? {
        try? file(key, koboID).resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate
    }

    static func removeAll(for koboID: String) {
        try? FileManager.default.removeItem(at: folder(koboID))
    }

    private static func folder(_ koboID: String) -> URL { root.appending(path: name(koboID)) }
    private static func file(_ key: String, _ koboID: String) -> URL { folder(koboID).appending(path: name(key)) }

    /// IDs are paths and names with any characters; hash them for the file system.
    private static func name(_ s: String) -> String {
        SHA256.hash(data: Data(s.utf8)).prefix(16).map { String(format: "%02x", $0) }.joined()
    }
}
