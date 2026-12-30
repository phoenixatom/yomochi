import SwiftUI
import UIKit

/// A book in the Kobo's library, with what the Kobo knows about reading it.
struct ReadingBook: Codable, Identifiable, Hashable {
    let id: String
    let title: String
    let author: String?
    let series: String?
    let seriesNumber: String?
    /// 0 not started, 1 reading, 2 finished.
    let status: Int
    let progress: Int
    let secondsRead: Int?
    let secondsLeft: Int?
    let lastRead: String?
    let finished: String?
    let timesStarted: Int?
    let pages: Int?
    let words: Int?
    let publisher: String?
    let isbn: String?
    let description: String?
    let cover: Bool

    var lastReadDate: Date? { KoboDate.parse(lastRead) }
    var finishedDate: Date? { KoboDate.parse(finished) }
    var seriesLabel: String? {
        guard let series, !series.isEmpty else { return nil }
        guard let n = seriesNumber, !n.isEmpty else { return series }
        return "\(series) #\(n)"
    }
}

struct ReadingStats: Codable, Hashable {
    let books: Int
    let reading: Int
    let finished: Int
    let notStarted: Int
    let secondsRead: Int
}

struct ReadingSummary: Codable {
    var reading: [ReadingBook]
    let finished: [ReadingBook]
    let byTime: [ReadingBook]
    let stats: ReadingStats
    /// Books hidden from the reading lists (nil from older agents).
    var hidden: [ReadingBook]?

    mutating func hide(_ book: ReadingBook) {
        reading.removeAll { $0.id == book.id }
        hidden = (hidden ?? []) + [book]
    }
}

struct Highlight: Codable, Hashable, Identifiable {
    let text: String?
    let note: String?
    let created: String?
    let type: String
    /// Where it is in the book, 0–100 (Kobo has no page numbers for sideloaded books).
    let position: Double?

    var positionLabel: String? { position.map { "\(Int($0.rounded()))%" } }
    var id: String { (created ?? "") + (text ?? "") + (note ?? "") }
}

struct BookDetail: Codable {
    let book: ReadingBook
    let highlights: [Highlight]
}

enum KoboDate {
    private static let plain: ISO8601DateFormatter = ISO8601DateFormatter()
    private static let fractional: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return f
    }()

    /// The Kobo stores dates as ISO 8601, sometimes with fractions or no zone.
    static func parse(_ s: String?) -> Date? {
        guard var s, !s.isEmpty else { return nil }
        if let d = plain.date(from: s) ?? fractional.date(from: s) { return d }
        if !s.hasSuffix("Z") { s += "Z" }
        return plain.date(from: s) ?? fractional.date(from: s)
    }
}

/// "7 hr, 30 min"
func readingTime(_ seconds: Int) -> String {
    if seconds < 60 { return "Under a minute" }
    return Duration.seconds(seconds).formatted(.units(allowed: [.hours, .minutes], width: .abbreviated))
}

/// A book cover from the Kobo's own cover cache, with a plain placeholder.
struct CoverImage: View {
    let client: KoboClient?
    let bookID: String?
    var width: CGFloat = 40

    @State private var image: UIImage?

    /// `book` is nil, or has no cover: only the placeholder is shown.
    init(client: KoboClient?, book: ReadingBook?, width: CGFloat = 40) {
        self.init(client: client, bookID: book?.cover == true ? book?.id : nil, width: width)
    }

    init(client: KoboClient?, bookID: String?, width: CGFloat = 40) {
        self.client = client
        self.bookID = bookID
        self.width = width
        // Already loaded: show it in the first frame, without a flash.
        if let client, let bookID {
            _image = State(initialValue: CoverCache.memory(bookID, for: client.koboID, small: width <= Self.smallWidth))
        }
    }

    /// Up to this width the Kobo's thumbnail is sharp enough.
    private static let smallWidth: CGFloat = 48

    var body: some View {
        ZStack {
            Rectangle().fill(.quaternary)
                .overlay(Image(systemName: "book.closed").foregroundStyle(.secondary))
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
                    .transition(.opacity)
            }
        }
        .frame(width: width, height: width * 1.5)
        .clipShape(RoundedRectangle(cornerRadius: width > 60 ? 6 : 3, style: .continuous))
        .accessibilityHidden(true)
        .task(id: [client?.koboID, bookID]) { await load() }
    }

    private func load() async {
        guard let client, let bookID else {
            image = nil
            return
        }
        for await loaded in CoverCache.images(bookID, client: client, small: width <= Self.smallWidth) {
            withAnimation(image == nil ? .easeOut(duration: 0.2) : nil) { image = loaded }
        }
    }
}

/// Covers in memory and on disk, per Kobo.
enum CoverCache {
    private static let shared = NSCache<NSString, UIImage>()

    private static func key(_ id: String, small: Bool) -> String { (small ? "cover-small:" : "cover:") + id }
    private static func memoryKey(_ id: String, _ koboID: String, _ small: Bool) -> NSString {
        "\(koboID)|\(key(id, small: small))" as NSString
    }

    static func memory(_ id: String, for koboID: String, small: Bool) -> UIImage? {
        shared.object(forKey: memoryKey(id, koboID, small))
    }

    /// The remembered cover if there is one, then a new one from the Kobo if
    /// it's missing or more than a day old.
    static func images(_ id: String, client: KoboClient, small: Bool) -> AsyncStream<UIImage> {
        AsyncStream { continuation in
            let task = Task.detached(priority: .userInitiated) {
                defer { continuation.finish() }
                let key = key(id, small: small), memoryKey = memoryKey(id, client.koboID, small)
                if let image = shared.object(forKey: memoryKey) {
                    continuation.yield(image)
                    return
                }
                if let data = DiskCache.data(key, for: client.koboID),
                   let image = await UIImage(data: data)?.byPreparingForDisplay() {
                    shared.setObject(image, forKey: memoryKey)
                    continuation.yield(image)
                    if let saved = DiskCache.date(key, for: client.koboID), saved.timeIntervalSinceNow > -86400 { return }
                }
                if let data = try? await client.coverData(id, small: small),
                   let image = await UIImage(data: data)?.byPreparingForDisplay() {
                    DiskCache.save(data, key, for: client.koboID)
                    shared.setObject(image, forKey: memoryKey)
                    continuation.yield(image)
                }
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }
}
