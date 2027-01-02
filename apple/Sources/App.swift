import AetherEngine
import SwiftUI

@main struct GhostCableApp: App {
    @StateObject private var store = Store(keeps: SelfTest.folder == nil)
    /// One engine for as long as the app runs.
    @StateObject private var engine = AetherEngine()

    var body: some Scene {
        WindowGroup {
            Root().environmentObject(store).environmentObject(engine).preferredColorScheme(.dark).tint(Look.accent)
                .task { if SelfTest.folder != nil { await SelfTest.run(store, engine) } else { async let u: Void = store.lookForUpdate(); await store.refresh(); await u } }
            #if os(macOS)
                .frame(minWidth: 900, minHeight: 560)
            #endif
        }
        #if os(macOS)
        .defaultSize(width: 1280, height: 800)
        #endif
    }
}

enum Look {
    static let accent = Color(red: 0.25, green: 0.90, blue: 0.88)
    static let back = LinearGradient(colors: [Color(red: 0.03, green: 0.07, blue: 0.10), Color(red: 0.05, green: 0.11, blue: 0.16)], startPoint: .top, endPoint: .bottom)
    static let card = Color.white.opacity(0.07)
    /// By its file: Image("ghost") only finds pictures in an asset catalogue.
    static let ghost: Image? = {
        guard let f = Bundle.main.path(forResource: "ghost", ofType: "png") else { return nil }
        #if os(macOS)
        return NSImage(contentsOfFile: f).map { Image(nsImage: $0) }
        #else
        return UIImage(contentsOfFile: f).map { Image(uiImage: $0) }
        #endif
    }()
}

struct Root: View {
    @EnvironmentObject var store: Store
    var body: some View {
        Group {
            if store.playlists.isEmpty { NavigationStack { AddPlaylist(first: true) } }
            else {
                TabView {
                    ForEach(Kind.allCases) { k in NavigationStack { Browse(kind: k) }.tabItem { Label(k.title, systemImage: k.icon) } }
                    NavigationStack { SettingsPage() }.tabItem { Label("Settings", systemImage: "gearshape") }
                }
            }
        }.background(Look.back.ignoresSafeArea())
    }
}

extension View {
    /// Our colours behind a form or a list, in place of the system's grey.
    @ViewBuilder func ownBackground() -> some View {
        #if os(tvOS)
        background(Look.back.ignoresSafeArea())
        #else
        scrollContentBackground(.hidden).background(Look.back.ignoresSafeArea())
        #endif
    }
}

/// What is being watched, with the channels to step through.
struct Watch: Identifiable { let id = UUID(); let name: String; let address: URL; let live: Bool; var list: [Title] = []; var at = 0 }

struct Browse: View {
    let kind: Kind
    @EnvironmentObject var store: Store
    @State private var category = ""
    @State private var search = ""
    @State private var watch: Watch?
    @State private var editing = false
    @State private var page: Title?
    private static let favorites = "\u{1}favorites"

    private var shown: [Title] {
        let every = store.catalogue.titles[kind] ?? []; let all = kind == .live && !store.hidden.isEmpty ? every.filter { store.isShown($0) } : every; let words = search.split(separator: " ")
        if !words.isEmpty { return all.filter { t in words.allSatisfy { t.name.localizedStandardContains($0) } } }
        if category == Self.favorites { return all.filter(store.isFavorite) }
        return category.isEmpty ? all : all.filter { $0.category == category }
    }

    var body: some View {
        let titles = shown
        ScrollView {
            if let v = store.newVersion { HStack { Text("Version \(v.version) is ready").bold(); Spacer(); Link("Get It", destination: v.page) }.padding(12).background(Look.card, in: RoundedRectangle(cornerRadius: 14)).padding([.horizontal, .top], Size.gap) }
            if let p = store.problem { Text(p).foregroundStyle(.orange).padding() }
            if titles.isEmpty {
                if store.loading { ProgressView("Loading \(kind.title)…").padding(60) }
                else { Text(search.isEmpty ? (category == Self.favorites ? "No favorites yet. Hold a title to add it." : "Nothing here.") : "Nothing found for “\(search)”.").foregroundStyle(.secondary).padding(60) }
            }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: kind == .live ? Size.channel : Size.poster), spacing: Size.gap)], spacing: Size.gap) {
                ForEach(Array(titles.enumerated()), id: \.element.id) { i, t in
                    Group {
                        if kind != .live { NavigationLink(value: t) { Card(title: t) } }
                        else { Button { if let a = t.address { watch = Watch(name: t.name, address: a, live: true, list: titles, at: i) } } label: { Card(title: t) } }
                    }
                    .buttonStyle(CardStyle())
                    .contextMenu { Button(store.isFavorite(t) ? "Remove from Favorites" : "Add to Favorites", systemImage: "star") { store.toggleFavorite(t) }; if kind == .live { Button("Hide This Channel", systemImage: "eye.slash") { store.toggleShown(t) } } }
                }
            }.padding(Size.gap)
        }
        .navigationTitle(kind.title)
        .searchable(text: $search, prompt: "Search \(kind.title)")
        .toolbar {
            if kind == .live { Button("Edit", systemImage: "eye.slash") { editing = true }.help("Hide or show channels") }
            Picker("Category", selection: $category) {
                Text("All").tag(""); Text("Favorites").tag(Self.favorites)
                ForEach((store.catalogue.categories[kind] ?? []).filter { kind != .live || store.isShown(category: $0.id) }) { Text($0.name).tag($0.id) }
            }
        }
        .navigationDestination(for: Title.self) { if $0.kind == .movies { MoviePage(movie: $0) } else { ShowPage(show: $0) } }
        .onChange(of: store.active?.id) { category = "" }
        .onChange(of: store.hidden) { if kind == .live && !store.isShown(category: category) { category = "" } }
        .navigationDestination(item: $page) { MoviePage(movie: $0) }.onReceive(SelfTest.page) { if kind == .live { page = $0 } }
        .onReceive(SelfTest.open) { if kind == .live { watch = $0 } }
        .onReceive(SelfTest.edit) { if kind == .live { editing = $0 } }
        .sheet(isPresented: $editing) { HideSheet() }
        .watching($watch)
        .background(Look.back.ignoresSafeArea())
    }
}

enum Size {
    #if os(tvOS)
    static let channel = 420.0, poster = 260.0, gap = 40.0
    #else
    static let channel = 240.0, poster = 140.0, gap = 14.0
    #endif
}

struct CardStyle: ButtonStyle {
    @Environment(\.isFocused) private var focused
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(Look.accent, lineWidth: focused ? 3 : 0)).scaleEffect(configuration.isPressed ? 0.97 : focused ? 1.05 : 1).animation(.easeOut(duration: 0.15), value: focused)
    }
}

struct Card: View {
    let title: Title
    @EnvironmentObject var store: Store
    var body: some View {
        let star = store.isFavorite(title)
        if title.kind == .live {
            HStack(spacing: 12) {
                Picture(url: title.picture, icon: "tv").frame(width: 56, height: 40)
                Text(title.name).lineLimit(2).multilineTextAlignment(.leading); Spacer(minLength: 0)
                if star { Image(systemName: "star.fill").foregroundStyle(Look.accent) }
            }.padding(12).frame(maxWidth: .infinity, minHeight: 64).background(Look.card, in: RoundedRectangle(cornerRadius: 14)).contentShape(Rectangle())
        } else {
            VStack(alignment: .leading, spacing: 6) {
                Picture(url: title.picture, icon: title.kind.icon).aspectRatio(2 / 3, contentMode: .fit).background(Look.card).clipShape(RoundedRectangle(cornerRadius: 14))
                    .overlay(alignment: .topTrailing) { if star { Image(systemName: "star.fill").foregroundStyle(Look.accent).padding(8) } }
                Text(title.name).font(.callout).lineLimit(2, reservesSpace: true).multilineTextAlignment(.leading)
            }.contentShape(Rectangle())
        }
    }
}

struct Picture: View {
    let url: URL?; let icon: String
    var body: some View {
        AsyncImage(url: url) { $0.resizable().scaledToFit() } placeholder: { Image(systemName: icon).font(.title2).foregroundStyle(.secondary) }.frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

struct ShowPage: View {
    let show: Title
    @EnvironmentObject var store: Store
    @State private var episodes: [Episode]?
    @State private var problem: String?
    @State private var watch: Watch?
    @State private var file: FileSheet.Of?
    var body: some View {
        List {
            if let problem { Text(problem).foregroundStyle(.orange) } else if episodes == nil { ProgressView() }
            ForEach(Array(Set((episodes ?? []).map(\.season))).sorted(), id: \.self) { s in
                Section("Season \(s)") {
                    ForEach((episodes ?? []).filter { $0.season == s }) { e in
                        Button { watch = Watch(name: "\(show.name), \(e.name)", address: e.address, live: false) } label: { Text("\(e.number). \(e.name)").frame(maxWidth: .infinity, alignment: .leading) }
                            .contextMenu { Button("File Info", systemImage: "info.circle") { file = FileSheet.Of(name: "\(show.name), \(e.name)", address: e.address) } }
                    }
                }
            }
        }
        .navigationTitle(show.name).ownBackground()
        .task { do { episodes = try await store.provider?.episodes(of: show) ?? [] } catch { problem = error.localizedDescription } }
        .sheet(item: $file) { FileSheet(of: $0) }
        .watching($watch)
    }
}

struct AddPlaylist: View {
    let first: Bool
    init(first: Bool = false) { self.first = first }
    @EnvironmentObject var store: Store
    @Environment(\.dismiss) private var dismiss
    @State private var form = Playlist.Form.xtream
    @State private var name = ""
    @State private var address = ""
    @State private var user = ""
    @State private var password = ""
    @State private var busy = false
    @State private var problem: String?
    var body: some View {
        Form {
            if first { Section { VStack(spacing: 12) { (Look.ghost ?? Image(systemName: "tv")).resizable().scaledToFit().frame(height: 190).accessibilityHidden(true); Text("Ghost Cable TV").font(.title.bold()); Text("Add your own playlist to start. Ghost Cable TV comes with no channels.").foregroundStyle(.secondary).multilineTextAlignment(.center) }.frame(maxWidth: .infinity).padding(.vertical, 8) } }
            Section {
                Picker("Type", selection: $form) { Text("Xtream Codes").tag(Playlist.Form.xtream); Text("M3U link").tag(Playlist.Form.m3u) }
                TextField("Name", text: $name)
                plain(TextField(form == .xtream ? "Server address" : "Link", text: $address))
                if form == .xtream { plain(TextField("Username", text: $user)); SecureField("Password", text: $password) }
            }
            if let problem { Text(problem).foregroundStyle(.orange) }
            Button { Task { await add() } } label: { if busy { ProgressView() } else { Text("Add Playlist") } }.disabled(busy || address.isEmpty || (form == .xtream && (user.isEmpty || password.isEmpty)))
            Section { Text("Looking for playlists and services? Visit GhostCable.vip").font(.footnote).foregroundStyle(.secondary) }
        }
        #if !os(tvOS)
        .formStyle(.grouped)
        #endif
        .navigationTitle("Add Playlist").ownBackground()
    }
    @ViewBuilder private func plain(_ f: some View) -> some View {
        #if os(macOS)
        f.autocorrectionDisabled()
        #else
        f.autocorrectionDisabled().textInputAutocapitalization(.never)
        #endif
    }
    private func add() async {
        busy = true; problem = nil; defer { busy = false }
        let host = URL(string: address)?.host
        do { try await store.add(Playlist(name: name.isEmpty ? host ?? "My Playlist" : name, form: form, address: address, user: user.trimmingCharacters(in: .whitespaces), password: password)); if !first { dismiss() } }
        catch { problem = error.localizedDescription }
    }
}

struct HideSheet: View {
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack { HidePage().toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } } } }
        #if os(macOS)
            .frame(width: 560, height: 520)
        #endif
    }
}

/// What Live TV shows: a switch for each category, and inside it one for each channel.
struct HidePage: View {
    @EnvironmentObject var store: Store
    var body: some View {
        let cats = store.catalogue.categories[.live] ?? []; let counts = Dictionary(grouping: store.catalogue.titles[.live] ?? [], by: \.category).mapValues(\.count)
        List {
            Section { Button("Show All") { store.show(categories: cats.map(\.id), true) }; Button("Hide All") { store.show(categories: cats.map(\.id), false) } } footer: { Text("Only what is on shows on Live TV. Nothing is deleted.") }
            ForEach(cats) { c in
                HStack {
                    Toggle(isOn: Binding(get: { store.isShown(category: c.id) }, set: { store.show(categories: [c.id], $0) })) { Text("\(c.name) (\(counts[c.id] ?? 0))") }
                    NavigationLink("Channels") { HideChannels(category: c) }.fixedSize()
                }
            }
        }.navigationTitle("Hide or Show Channels").ownBackground()
    }
}
struct HideChannels: View {
    let category: Category
    @EnvironmentObject var store: Store
    var body: some View {
        List {
            Section { Button("Show All") { store.showChannels(of: category.id, true) }; Button("Hide All") { store.showChannels(of: category.id, false) } }
            ForEach((store.catalogue.titles[.live] ?? []).filter { $0.category == category.id }) { t in Toggle(t.name, isOn: Binding(get: { store.isShown(t) }, set: { _ in store.toggleShown(t) })) }
        }.navigationTitle(category.name).ownBackground()
    }
}

struct SettingsPage: View {
    @EnvironmentObject var store: Store
    @State private var removing: Playlist?
    var body: some View {
        List {
            Section("Playlists") {
                ForEach(store.playlists) { p in
                    HStack {
                        Button { store.use(p) } label: { Label(p.name, systemImage: p.id == store.active?.id ? "checkmark.circle.fill" : "circle") }
                        Spacer(); Button("Remove", role: .destructive) { removing = p }
                    }.buttonStyle(.borderless)
                }
                NavigationLink("Add Playlist") { AddPlaylist() }
                NavigationLink("Hide or Show Channels") { HidePage() }
                Button("Update Now") { Task { await store.refresh() } }.disabled(store.loading)
            }
            Section("About") {
                Text("Ghost Cable TV \(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")")
                Text("A player only: it comes with no channels.").foregroundStyle(.secondary)
                Link("Source code and licenses", destination: URL(string: "https://github.com/Nucl3arTurtl3/Ghost-Player")!)
                Text("Plays with AetherEngine by Vincent Herbst (LGPL-3.0, github.com/superuser404notfound/AetherEngine), FFmpeg (LGPL-2.1-or-later), dav1d (BSD) and libdovi by quietvoid (MIT).").font(.footnote).foregroundStyle(.secondary)
            }
        }
        .navigationTitle("Settings").ownBackground()
        .confirmationDialog("Remove \(removing?.name ?? "")?", isPresented: .init(get: { removing != nil }, set: { if !$0 { removing = nil } }), presenting: removing) { p in Button("Remove", role: .destructive) { store.remove(p) } }
    }
}
