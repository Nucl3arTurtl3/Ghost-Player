import Foundation
import Security
import SwiftUI

/// Playlists with their logins, in the device's own keychain: never in a file.
enum Vault {
    private static let item: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "Ghost Cable TV", kSecAttrAccount as String: "playlists"]
    static func read() -> [Playlist] {
        var out: CFTypeRef?
        guard SecItemCopyMatching(item.merging([kSecReturnData as String: true]) { a, _ in a } as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return [] }
        return (try? JSONDecoder().decode([Playlist].self, from: d)) ?? []
    }
    @discardableResult static func write(_ all: [Playlist]) -> Bool {
        guard let d = try? JSONEncoder().encode(all) else { return false }
        let now = SecItemUpdate(item as CFDictionary, [kSecValueData as String: d] as CFDictionary)
        return now == errSecSuccess || (now == errSecItemNotFound && SecItemAdd(item.merging([kSecValueData as String: d]) { a, _ in a } as CFDictionary, nil) == errSecSuccess)
    }
}

@MainActor final class Store: ObservableObject {
    @Published private(set) var playlists: [Playlist]
    @Published private(set) var active: Playlist?
    @Published private(set) var catalogue = Catalogue()
    @Published private(set) var loading = false
    @Published var problem: String?
    @Published private(set) var favorites: Set<String>
    /// Live TV without these: "<playlist>/cat/<category>" and "<playlist>/<channel>".
    @Published private(set) var hidden: Set<String>
    @Published private(set) var newVersion: NewVersion?
    private let keeps: Bool
    private var turn = 0

    /// `keeps` off: a test run, which leaves the person's own playlists alone.
    init(keeps: Bool = true) {
        self.keeps = keeps
        playlists = keeps ? Vault.read() : []
        favorites = keeps ? Set(UserDefaults.standard.stringArray(forKey: "favorites") ?? []) : []
        hidden = keeps ? Set(UserDefaults.standard.stringArray(forKey: "hidden") ?? []) : []
        let last = UserDefaults.standard.string(forKey: "active")
        active = playlists.first { $0.id == last } ?? playlists.first
    }

    var provider: Provider? { active.map(Provider.init) }

    /// Tried first: a login that doesn't work is not saved.
    func add(_ p: Playlist) async throws {
        let c = try await Provider(playlist: p).load()
        turn += 1; playlists.append(p); active = p; catalogue = c; loading = false; problem = nil
        if keeps { UserDefaults.standard.set(p.id, forKey: "active"); if !Vault.write(playlists) { problem = "This playlist works, but it couldn't be saved on this device." } }
    }
    func use(_ p: Playlist) { active = p; catalogue = Catalogue(); if keeps { UserDefaults.standard.set(p.id, forKey: "active") }; Task { await refresh() } }
    func remove(_ p: Playlist) {
        playlists.removeAll { $0.id == p.id }; if keeps { Vault.write(playlists) }
        setHidden(hidden.filter { !$0.hasPrefix("\(p.id)/") })
        if active?.id == p.id { active = nil; catalogue = Catalogue(); if let next = playlists.first { use(next) } }
    }
    func refresh() async {
        guard let p = active else { return }
        turn += 1; let mine = turn; loading = true; problem = nil
        do { let c = try await Provider(playlist: p).load(); if mine == turn { catalogue = c } } catch { if mine == turn { problem = error.localizedDescription } }
        if mine == turn { loading = false }
    }

    /// A newer release for the Mac; the other Apple devices get theirs from the App Store.
    func lookForUpdate() async {
        #if os(macOS)
        newVersion = try? await NewVersion.look(than: Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "0")
        #endif
    }

    // What Live TV shows.
    private func cat(_ id: String) -> String { "\(active?.id ?? "")/cat/\(id)" }
    private func setHidden(_ s: Set<String>) { hidden = s; if keeps { UserDefaults.standard.set(Array(s), forKey: "hidden") } }
    func isShown(category: String) -> Bool { !hidden.contains(cat(category)) }
    func isShown(_ t: Title) -> Bool { !hidden.contains(key(t)) && isShown(category: t.category) }
    func show(categories: [String], _ on: Bool) { setHidden(on ? hidden.subtracting(categories.map(cat)) : hidden.union(categories.map(cat))) }
    private func channels(_ category: String) -> Set<String> { Set((catalogue.titles[.live] ?? []).filter { $0.category == category }.map(key)) }
    func showChannels(of category: String, _ on: Bool) { let all = channels(category); setHidden((on ? hidden.subtracting(all) : hidden.union(all)).subtracting([cat(category)])) }
    /// One channel of a hidden category comes back alone, not the rest with it.
    func toggleShown(_ t: Title) {
        if !isShown(category: t.category) { setHidden(hidden.union(channels(t.category)).subtracting([key(t), cat(t.category)])) }
        else { setHidden(hidden.symmetricDifference([key(t)])) }
    }

    private func key(_ t: Title) -> String { "\(active?.id ?? "")/\(t.id)" }
    func isFavorite(_ t: Title) -> Bool { favorites.contains(key(t)) }
    func toggleFavorite(_ t: Title) { if favorites.remove(key(t)) == nil { favorites.insert(key(t)) }; if keeps { UserDefaults.standard.set(Array(favorites), forKey: "favorites") } }
}

/// A newer release of everything, "v1.44.0".
struct NewVersion: Equatable {
    let version: String; let page: URL
    private struct Release: Decodable { let tag_name: String; let html_url: String; let draft: Bool; let prerelease: Bool }
    static func look(than now: String) async throws -> NewVersion? {
        var r = URLRequest(url: URL(string: "https://api.github.com/repos/Nucl3arTurtl3/Ghost-Player/releases?per_page=30")!); r.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
        return try newest(in: try await URLSession.shared.data(for: r).0, than: now)
    }
    static func newest(in answer: Data, than now: String) throws -> NewVersion? {
        func newer(_ a: String, _ b: String) -> Bool { a.compare(b, options: .numeric) == .orderedDescending }
        return try JSONDecoder().decode([Release].self, from: answer).filter { !$0.draft && !$0.prerelease && $0.tag_name.wholeMatch(of: /v[0-9.]+/) != nil && $0.html_url.hasPrefix("https://github.com/") }
            .compactMap { r in URL(string: r.html_url).map { NewVersion(version: String(r.tag_name.dropFirst()), page: $0) } }
            .filter { newer($0.version, now) }.max { newer($1.version, $0.version) }
    }
}
