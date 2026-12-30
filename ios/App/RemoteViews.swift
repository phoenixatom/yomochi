import SwiftUI

/// Adds a Kobo by its link code, for when it isn't on this Wi‑Fi.
struct AddKoboView: View {
    let add: (LinkCode, String) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var code = ""
    @State private var name = ""
    @FocusState private var codeFocused: Bool

    private var link: LinkCode? { LinkCode(code) }
    private var hasTypo: Bool { link == nil && LinkCode.characters(in: code).count >= 20 }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Link Code", text: $code, prompt: Text("XXXX-XXXX-XXXX-XXXX-XXXX"))
                        .font(.body.monospaced())
                        .textInputAutocapitalization(.characters)
                        .autocorrectionDisabled()
                        .keyboardType(.asciiCapable)
                        .focused($codeFocused)
                        .onChange(of: code) { _, text in
                            let formatted = LinkCode.format(text)
                            if formatted != text { code = formatted }
                        }
                } footer: {
                    if hasTypo {
                        Text("That code has a typo somewhere. Check it against your Kobo.")
                            .foregroundStyle(.red)
                    } else {
                        Text("Tap Yomochi link code in the Kobo’s menu to see it. It’s also in Settings on a phone that’s on the same Wi‑Fi as the Kobo.")
                    }
                }
                Section {
                    TextField("Name", text: $name, prompt: Text("Kobo"))
                        .textInputAutocapitalization(.words)
                } header: {
                    Text("Name")
                }
            }
            .navigationTitle("Add a Kobo")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel", role: .cancel) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Add") {
                        guard let link else { return }
                        let name = name.trimmingCharacters(in: .whitespaces)
                        dismiss()
                        add(link, name.isEmpty ? "Kobo" : name)
                    }
                    .disabled(link == nil)
                }
            }
            .onAppear { codeFocused = true }
        }
    }
}

/// Turns sending from anywhere on or off for a Kobo, and shows its code.
struct RemoteSection: View {
    let link: LinkCode?
    let isBusy: Bool
    let turn: (Bool) -> Void

    var body: some View {
        Section {
            Toggle("Send from Anywhere", isOn: Binding { link != nil } set: { turn($0) })
                .disabled(isBusy)
            if let link { LinkCodeRows(link: link) }
        } footer: {
            Text(link == nil
                 ? "Send books when you’re not on the same Wi‑Fi. They’re encrypted on this iPhone and wait online until your Kobo’s Wi‑Fi is on, for up to 7 days."
                 : "Anyone with this code can send books to this Kobo and open the ones that are waiting. Turning this off makes the code stop working.")
        }
    }
}

/// The code itself, and ways to pass it on.
struct LinkCodeRows: View {
    let link: LinkCode
    @State private var copied = false

    var body: some View {
        Text(link.formatted)
            .font(.callout.monospaced())
            .lineLimit(1)
            .minimumScaleFactor(0.6)
            .textSelection(.enabled)
            .accessibilityLabel("Link code")
            .accessibilityValue(link.formatted.map(String.init).joined(separator: " "))
        Button(copied ? "Copied" : "Copy Code") {
            UIPasteboard.general.string = link.formatted
            copied = true
        }
        .sensoryFeedback(.success, trigger: copied) { $1 }
        // The part after # stays in the browser; the server never sees it.
        ShareLink("Share a Page to Send Books", item: URL(string: "https://yomochi.seastack.mv/send#\(link.formatted)")!)
            .labelStyle(.titleOnly)
    }
}

/// Books in the mailbox that the Kobo hasn't collected yet.
struct WaitingCard: View {
    let books: [SentBooks.Book]

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(books.count == 1 ? "1 Book Waiting" : "\(books.count) Books Waiting")
                .font(.headline)
            ForEach(books.prefix(5)) { book in
                Text(book.name.isEmpty ? "Sent from another device" : BookName.title(book.name))
                    .foregroundStyle(book.name.isEmpty ? .secondary : .primary)
                    .lineLimit(1)
                    .truncationMode(.middle)
            }
            if books.count > 5 {
                Text("and \(books.count - 5) more").foregroundStyle(.secondary)
            }
            Text("They’re collected when the e-reader’s Wi‑Fi is on. To get them right away, tap Get sent books in its menu.")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
        .card()
        .accessibilityElement(children: .combine)
    }
}
