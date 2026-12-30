import SwiftUI
import UIKit

/// A pretend Kobo that lives in the app, to look around without one.
/// It answers the same requests as a real Kobo; nothing leaves the phone.
final class SampleKobo: URLProtocol {
    static let id = "Sample Kobo"
    static let address = URL(string: "http://sample.yomochi.invalid")!

    struct Title {
        let title, author: String
        /// Covers by Standard Ebooks, in the public domain (CC0).
        var image: String?
        let color: UIColor
        var status = 0, progress = 0, read = 0, left = 0
        var file: String { "Books/\(author) - \(title).kepub.epub" }
        var id: String { "file:///mnt/onboard/" + file }
    }

    /// Changes last until the app quits.
    private static let lock = NSLock()
    private static var hidden: [String] = []
    private static var settings: [String: Any] = [
        "name": "", "kepub": true, "metadata": true, "cleanNames": true, "googleApiKeySet": false, "hardcoverTokenSet": false,
        "providers": [["id": "apple", "enabled": true], ["id": "openlibrary", "enabled": true], ["id": "google", "enabled": true],
                      ["id": "hardcover", "enabled": false]],
    ]
    private static var books: [Title] = [
        .init(title: "Pride and Prejudice", author: "Jane Austen", image: "pride", color: UIColor(red: 0.55, green: 0.20, blue: 0.25, alpha: 1), status: 1, progress: 64, read: 21_600, left: 12_240),
        .init(title: "Moby-Dick", author: "Herman Melville", image: "moby", color: UIColor(red: 0.12, green: 0.27, blue: 0.42, alpha: 1), status: 1, progress: 18, read: 9_900, left: 52_000),
        .init(title: "Frankenstein", author: "Mary Shelley", image: "frankenstein", color: UIColor(red: 0.16, green: 0.22, blue: 0.20, alpha: 1), status: 1, progress: 41, read: 8_200, left: 11_800),
        .init(title: "Jane Eyre", author: "Charlotte Brontë", image: "eyre", color: UIColor(red: 0.42, green: 0.29, blue: 0.46, alpha: 1), status: 2, progress: 100, read: 48_300),
        .init(title: "The Time Machine", author: "H. G. Wells", image: "time", color: UIColor(red: 0.72, green: 0.45, blue: 0.17, alpha: 1), status: 2, progress: 100, read: 9_800),
        .init(title: "Dracula", author: "Bram Stoker", image: "dracula", color: UIColor(red: 0.30, green: 0.08, blue: 0.10, alpha: 1), status: 2, progress: 100, read: 39_400),
        .init(title: "Little Women", author: "Louisa May Alcott", image: "women", color: UIColor(red: 0.20, green: 0.42, blue: 0.40, alpha: 1)),
        .init(title: "The Secret Garden", author: "Frances Hodgson Burnett", image: "garden", color: UIColor(red: 0.30, green: 0.45, blue: 0.24, alpha: 1)),
    ]

    override class func canInit(with request: URLRequest) -> Bool { request.url?.host() == address.host() }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        Self.lock.lock()
        let (status, type, body) = Self.answer(request)
        Self.lock.unlock()
        let response = HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil, headerFields: ["Content-Type": type])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: body)
        client?.urlProtocolDidFinishLoading(self)
    }

    private static func answer(_ request: URLRequest) -> (Int, String, Data) {
        let url = request.url!, method = request.httpMethod ?? "GET"
        let query = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "id" }?.value
        func json(_ value: Any, _ status: Int = 200) -> (Int, String, Data) {
            (status, "application/json", (try? JSONSerialization.data(withJSONObject: value)) ?? Data())
        }
        switch (method, url.path()) {
        case (_, "/api/info"):
            let name = settings["name"] as? String ?? ""
            return json(["name": id, "model": id, "serial": "", "firmware": "", "battery": ["level": 82, "charging": false],
                         "free": 24_300_000_000, "total": 29_800_000_000, "books": books.count, "locked": false,
                         "displayName": name.isEmpty ? id : name])
        case ("GET", "/api/books"):
            return json(["books": books.enumerated().map { index, b in
                ["name": b.file, "size": 640_000 + index * 91_000, "mtime": 1_790_000_000 - index * 86_400, "title": b.title,
                 "author": b.author, "inLibrary": true, "id": b.id, "progress": b.progress, "cover": true] as [String: Any]
            }])
        case (_, "/api/reading"):
            let shown = books.filter { !hidden.contains($0.id) }
            return json([
                "reading": shown.filter { $0.status == 1 }.map(reading), "finished": books.filter { $0.status == 2 }.map(reading),
                "byTime": books.filter { $0.read > 0 }.sorted { $0.read > $1.read }.map(reading),
                "hidden": books.filter { hidden.contains($0.id) }.map(reading),
                "stats": ["books": books.count, "reading": books.count { $0.status == 1 }, "finished": books.count { $0.status == 2 },
                          "notStarted": books.count { $0.status == 0 }, "secondsRead": books.reduce(0) { $0 + $1.read }],
            ])
        case (_, "/api/book"):
            guard let book = books.first(where: { $0.id == query }) else { return json(["error": "no such book"], 404) }
            let quotes: [[String: Any]] = book.title != "Pride and Prejudice" ? [] : [
                ["type": "highlight", "text": "I declare after all there is no enjoyment like reading!", "position": 15.2, "created": "2026-10-01"],
                ["type": "highlight", "text": "Till this moment I never knew myself.", "position": 57.8, "created": "2026-10-04"],
            ]
            return json(["book": reading(book), "highlights": quotes])
        case (_, "/api/cover"):
            guard let book = books.first(where: { $0.id == query }) else { return json(["error": "no cover"], 404) }
            return (200, "image/jpeg", cover(book))
        case (_, "/api/settings"):
            if method == "PUT", let body = body(of: request),
               let changes = try? JSONSerialization.jsonObject(with: body) as? [String: Any] {
                hidden = changes["hidden"] as? [String] ?? hidden
                settings.merge(changes) { $1 }
            }
            settings["hidden"] = hidden
            return json(["settings": settings, "pin": false])
        case (_, "/api/remote"):
            return json(["on": false])
        case (_, "/api/rescan"):
            return json(["ok": true, "done": true, "method": "sample"])
        case ("PUT", let path) where path.hasPrefix("/api/books/"):
            let name = url.lastPathComponent
            if !books.contains(where: { $0.title == BookName.title(name) }) {
                books.insert(.init(title: BookName.title(name), author: "", color: .darkGray), at: 0)
            }
            return json(["name": name, "converted": name.hasSuffix(".epub")])
        case ("DELETE", let path) where path.hasPrefix("/api/books/"):
            books.removeAll { path.removingPercentEncoding?.hasSuffix($0.file) == true }
            return json(["deleted": path])
        default:
            return json(["error": "The sample Kobo can’t do that."], 400)
        }
    }

    private static func reading(_ b: Title) -> [String: Any] {
        ["id": b.id, "title": b.title, "author": b.author, "status": b.status, "progress": b.progress, "secondsRead": b.read,
         "secondsLeft": b.left, "cover": true, "lastRead": b.status > 0 ? "2026-10-08T19:51:21Z" : "",
         "finished": b.status == 2 ? "2026-09-20T20:10:00Z" : ""]
    }

    /// URLSession hands protocols the body as a stream.
    private static func body(of request: URLRequest) -> Data? {
        if let body = request.httpBody { return body }
        guard let stream = request.httpBodyStream else { return nil }
        stream.open()
        defer { stream.close() }
        var data = Data(), buffer = [UInt8](repeating: 0, count: 4096)
        while case let n = stream.read(&buffer, maxLength: buffer.count), n > 0 { data.append(buffer, count: n) }
        return data
    }

    private static func cover(_ book: Title) -> Data {
        if let image = book.image.flatMap({ UIImage(named: "Sample-" + $0) }), let data = image.jpegData(compressionQuality: 0.9) { return data }
        let size = CGSize(width: 360, height: 540)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: size, format: format).jpegData(withCompressionQuality: 0.9) { context in
            book.color.setFill()
            context.fill(CGRect(origin: .zero, size: size))
            UIColor.white.withAlphaComponent(0.35).setStroke()
            UIBezierPath(rect: CGRect(x: 22, y: 22, width: 316, height: 496)).stroke()
            let style = NSMutableParagraphStyle()
            style.alignment = .center
            func text(_ s: String, _ font: UIFont, y: CGFloat, height: CGFloat) {
                (s as NSString).draw(in: CGRect(x: 40, y: y, width: 280, height: height),
                                     withAttributes: [.font: font, .foregroundColor: UIColor.white, .paragraphStyle: style])
            }
            text(book.title, UIFont(name: "Georgia-Bold", size: 40) ?? .boldSystemFont(ofSize: 40), y: 140, height: 200)
            text(book.author.uppercased(), .systemFont(ofSize: 17, weight: .medium), y: 440, height: 50)
        }
    }
}
