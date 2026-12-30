import SwiftUI

/// Every book on the Kobo: search, open details, swipe to delete.
struct LibraryView: View {
    let client: KoboClient?
    let model: String
    let books: [Book]
    let delete: (Book) async -> Void
    let reload: () async -> Void

    @State private var query = ""
    @State private var deleting: Book?
    @AppStorage("librarySort") private var sort = Sort.recent

    enum Sort: String, CaseIterable, Identifiable {
        case recent = "Recently Added", title = "Title", author = "Author"
        var id: String { rawValue }
    }

    private var shown: [Book] {
        let found = query.isEmpty ? books : books.filter {
            $0.displayTitle.localizedStandardContains(query) || ($0.author ?? "").localizedStandardContains(query)
        }
        func ordered(_ a: String, _ b: String) -> Bool { a.localizedStandardCompare(b) == .orderedAscending }
        return switch sort {
        case .recent: found.sorted { $0.mtime > $1.mtime }
        case .title: found.sorted { ordered($0.displayTitle, $1.displayTitle) }
        case .author: found.sorted { ordered($0.author ?? "", $1.author ?? "") }
        }
    }

    var body: some View {
        let shown = shown
        List {
            Section {
                ForEach(shown, id: \.listID) { book in
                    row(book)
                        .swipeActions {
                            // Not .destructive: the row stays until it's confirmed.
                            Button("Delete", systemImage: "trash") { deleting = book }
                                .tint(.red)
                        }
                }
            } footer: {
                if books.contains(where: { $0.inLibrary == false }) {
                    Text(BookName.importHint)
                }
            }
        }
        .overlay {
            if books.isEmpty {
                ContentUnavailableView("No Books", systemImage: "books.vertical",
                                       description: Text("Books you send will appear here."))
            } else if shown.isEmpty {
                ContentUnavailableView.search(text: query)
            }
        }
        .navigationTitle("Library")
        .navigationSubtitle(model)
        .searchable(text: $query, prompt: "Search Books")
        .refreshable { await reload() }
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu("Sort", systemImage: "arrow.up.arrow.down") {
                    Picker("Sort By", selection: $sort) {
                        ForEach(Sort.allCases) { Text($0.rawValue).tag($0) }
                    }
                }
            }
        }
        .alert("Delete “\(deleting?.displayTitle ?? "")”?",
               isPresented: Binding { deleting != nil } set: { if !$0 { deleting = nil } },
               presenting: deleting) { book in
            Button("Delete", role: .destructive) { Task { await delete(book) } }
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text("It will be removed from \(model). This can’t be undone.")
        }
    }

    @ViewBuilder private func row(_ book: Book) -> some View {
        if let id = book.id, book.inLibrary == true {
            NavigationLink {
                BookDetailView(client: client, bookID: id, title: book.displayTitle)
            } label: {
                BookRow(client: client, book: book)
            }
        } else {
            BookRow(client: client, book: book)
        }
    }
}

struct BookRow: View {
    let client: KoboClient?
    let book: Book

    var body: some View {
        HStack(spacing: 14) {
            CoverImage(client: client, bookID: book.cover == true ? book.id : nil, width: 40)
            VStack(alignment: .leading, spacing: 3) {
                Text(book.displayTitle)
                    .lineLimit(2)
                Text(details)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                if book.inLibrary == false {
                    Text("Not in library yet")
                        .font(.subheadline)
                        .foregroundStyle(.orange)
                }
            }
        }
        .padding(.vertical, 2)
    }

    private var details: String {
        var parts: [String] = []
        if let author = book.author, !author.isEmpty { parts.append(author) }
        parts.append(BookName.format(book.name))
        if let progress = book.progress, progress > 0 {
            parts.append("\(progress)% read")
        } else {
            parts.append(ByteCountFormatter.string(fromByteCount: book.size, countStyle: .file))
        }
        return parts.joined(separator: " · ")
    }
}
