import SwiftUI

extension URL {
    static let privacyPolicy = URL(string: "https://yomochi.seastack.mv/privacy")!
}

/// Settings for one Kobo. They're stored on the Kobo, so they apply to
/// books sent from the app, the Share sheet and the browser alike.
struct SettingsView: View {
    let kobo: Kobo
    /// What it's called now, and what it would be called without a name.
    let name: String
    let model: String
    let finder: KoboFinder
    let add: (LinkCode, String) -> Void
    let forget: () -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var settings: KoboSettings?
    /// The settings as they are on the Kobo.
    @State private var saved: KoboSettings?
    @State private var hiddenBooks: [ReadingBook] = []
    @State private var hasPIN = false
    @State private var error: String?
    @State private var pinSheet: PINAction?
    @State private var confirmRemovePIN = false
    @State private var confirmForget = false
    @State private var closing = false
    @State private var link: LinkCode?
    /// Whether the Kobo's software knows about sending from anywhere.
    @State private var hasRemote = false
    @State private var remoteBusy = false
    @State private var addingKobo = false

    enum PINAction: String, Identifiable {
        case set, change
        var id: String { rawValue }
    }

    var body: some View {
        NavigationStack {
            Form {
                if let error {
                    Section {
                        Label(error, systemImage: "exclamationmark.triangle")
                            .foregroundStyle(.secondary)
                    }
                }
                if let settings {
                    nameSection(settings)
                    arrivalSection(settings)
                    if hasRemote, !kobo.isSample {
                        RemoteSection(link: link, isBusy: remoteBusy) { on in Task { await setRemote(on) } }
                    }
                    if !hiddenBooks.isEmpty {
                        hiddenSection
                    }
                    if !kobo.isSample { pinSection }
                } else if error == nil, !kobo.linkOnly {
                    ProgressView().frame(maxWidth: .infinity)
                }
                if settings == nil, let link {
                    Section {
                        LinkCodeRows(link: link)
                    } header: {
                        Text("Send from Anywhere")
                    } footer: {
                        Text("The other settings are kept on the Kobo. They’re here when it’s awake and on the same Wi‑Fi.")
                    }
                }
                if settings != nil || error != nil || kobo.linkOnly {
                    Section {
                        Button("Add Another Kobo…") { addingKobo = true }
                    }
                    forgetSection
                }
                Section {
                    Link("Privacy Policy", destination: .privacyPolicy)
                }
            }
            .navigationTitle(name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") {
                        // Save a name that's still being typed.
                        Task {
                            closing = true
                            defer { closing = false }
                            // Stay open if it couldn't be saved, to show why.
                            guard await save() else { return }
                            dismiss()
                            await finder.refresh(kobo)
                        }
                    }
                    .disabled(closing)
                }
            }
            .task { await load() }
            .sheet(isPresented: $addingKobo) {
                AddKoboView { link, name in
                    dismiss()
                    add(link, name)
                }
            }
            .sheet(item: $pinSheet) { action in
                PINEntryView(title: action == .set ? "Set PIN" : "Change PIN",
                             message: "4 to 8 digits. Phones and browsers will need it to see or send books.",
                             button: "Save") { newPIN in
                    await savePIN(newPIN)
                }
            }
            .confirmationDialog("Turn off the PIN?", isPresented: $confirmRemovePIN, titleVisibility: .visible) {
                Button("Turn Off PIN", role: .destructive) { Task { await removePIN() } }
            } message: {
                Text("Anyone on your Wi‑Fi will be able to see, send and delete books on this Kobo.")
            }
        }
    }

    private func nameSection(_ current: KoboSettings) -> some View {
        Section {
            TextField(model, text: Binding {
                settings?.name ?? ""
            } set: { value in
                settings?.name = value
            })
            .textInputAutocapitalization(.words)
            .submitLabel(.done)
            .onSubmit { Task { await save(); await finder.refresh(kobo) } }
        } header: {
            Text("Name")
        } footer: {
            Text("Helps tell your Kobos apart, like “Sam’s Libra”. Leave empty to use the model name.")
        }
    }

    private func arrivalSection(_ current: KoboSettings) -> some View {
        Section {
            Toggle("Convert to KEPUB", isOn: binding(\.kepub))
            Toggle("Fix Missing Details", isOn: binding(\.metadata))
            if current.metadata {
                NavigationLink {
                    SourcesView(settings: Binding { self.settings ?? current } set: { self.settings = $0 },
                                save: { await save() }, setSecret: setSecret)
                } label: {
                    LabeledContent("Details Sources",
                                   value: current.providers.first(where: \.enabled)?.name ?? "None")
                }
            }
            Toggle("Rename as Author – Title", isOn: binding(\.cleanNames))
        } header: {
            Text("When Books Arrive")
        } footer: {
            Text("KEPUB is Kobo’s own format: faster page turns and reading stats. Fix Missing Details looks up the title, author and cover when a book’s own details are missing or messy, which sends the title and author to the sources you choose.")
        }
    }

    private var hiddenSection: some View {
        Section {
            ForEach(hiddenBooks) { book in
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(book.title).lineLimit(1)
                        if let author = book.author, !author.isEmpty {
                            Text(author).font(.footnote).foregroundStyle(.secondary).lineLimit(1)
                        }
                    }
                    Spacer()
                    Button("Show") { Task { await unhide(book) } }
                        .buttonStyle(.bordered)
                        .controlSize(.small)
                }
            }
        } header: {
            Text("Hidden from Reading")
        } footer: {
            Text("These books aren’t shown in Continue Reading. They’re still on the Kobo.")
        }
    }

    private var forgetSection: some View {
        Section {
            Button("Forget This Kobo", role: .destructive) { confirmForget = true }
                .confirmationDialog("Forget \(name)?", isPresented: $confirmForget, titleVisibility: .visible) {
                    Button("Forget", role: .destructive) {
                        dismiss()
                        forget()
                    }
                } message: {
                    Text(kobo.linkOnly ? "To add it again you’ll need its link code."
                         : kobo.isSample ? "You can add it again when there are no other Kobos."
                         : "Its books aren’t touched. It comes back when Yomochi finds it on your Wi‑Fi again.")
                }
        }
    }

    private func unhide(_ book: ReadingBook) async {
        guard let client = await finder.client(for: kobo) else { return }
        let remaining = hiddenBooks.filter { $0.id != book.id }
        do {
            try await client.setHidden(remaining.map(\.id))
            withAnimation { hiddenBooks = remaining }
        } catch {
            self.error = error.localizedDescription
        }
    }

    private var pinSection: some View {
        Section {
            if hasPIN {
                Button("Change PIN…") { pinSheet = .change }
                Button("Turn Off PIN", role: .destructive) { confirmRemovePIN = true }
            } else {
                Button("Set PIN…") { pinSheet = .set }
            }
        } header: {
            Text("PIN")
        } footer: {
            Text(hasPIN
                 ? "If you forget the PIN, open Yomochi status in the Kobo’s menu to see it, or tap Yomochi remove PIN."
                 : "Optional. Without a PIN, anyone on your Wi‑Fi can see, send and delete books on this Kobo.")
        }
    }

    private func binding(_ key: WritableKeyPath<KoboSettings, Bool>) -> Binding<Bool> {
        Binding {
            settings?[keyPath: key] ?? false
        } set: { value in
            settings?[keyPath: key] = value
            Task { await save() }
        }
    }

    private func setRemote(_ on: Bool) async {
        guard let client = await finder.client(for: kobo) else { return }
        remoteBusy = true
        defer { remoteBusy = false }
        do {
            let remote = try await client.setRemote(on: on)
            withAnimation { link = remote.link }
            finder.updateLink(link, for: kobo)
            error = nil
        } catch {
            self.error = error.localizedDescription
        }
    }

    private func load() async {
        link = PINStore.link(for: kobo.id)
        if kobo.linkOnly { return }
        guard let client = await finder.client(for: kobo) else {
            error = "Couldn’t reach this Kobo."
            return
        }
        do {
            settings = try await client.settings()
            saved = settings
            hasPIN = finder.info[kobo.id]?.locked == true
            error = nil
            async let hidden = (try? client.reading())?.hidden ?? []
            if let remote = try? await client.remote() {
                hasRemote = true
                link = remote.link
                finder.updateLink(link, for: kobo)
            }
            hiddenBooks = await hidden
        } catch {
            self.error = error.localizedDescription
        }
    }

    /// Stores a key or token on the Kobo. Returns an error message, or nil.
    private func setSecret(_ field: String, _ value: String) async -> String? {
        guard let client = await finder.client(for: kobo) else { return "Couldn’t reach this Kobo." }
        do {
            try await client.setSecret(field, to: value)
            settings = try await client.settings()
            saved = settings
            return nil
        } catch {
            return error.localizedDescription
        }
    }

    /// Returns false if there were changes that couldn't be saved.
    @discardableResult private func save() async -> Bool {
        guard let settings, settings != saved else { return true }
        guard let client = await finder.client(for: kobo) else { return false }
        do {
            try await client.save(settings)
            saved = settings
            error = nil
            return true
        } catch {
            self.error = "Couldn’t save. \(error.localizedDescription)"
            return false
        }
    }

    private func savePIN(_ newPIN: String) async -> String? {
        guard let client = await finder.client(for: kobo) else { return "Couldn’t reach this Kobo." }
        do {
            try await client.setPIN(newPIN)
            PINStore.save(newPIN, for: kobo.id)
            hasPIN = true
            await finder.refresh(kobo)
            return nil
        } catch {
            return error.localizedDescription
        }
    }

    private func removePIN() async {
        guard let client = await finder.client(for: kobo) else { return }
        do {
            try await client.removePIN()
            PINStore.save(String?.none, for: kobo.id)
            hasPIN = false
            await finder.refresh(kobo)
        } catch {
            self.error = error.localizedDescription
        }
    }
}
