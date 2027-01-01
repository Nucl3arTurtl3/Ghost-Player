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
    private let keeps: Bool
    private var turn = 0

    /// `keeps` off: a test run, which leaves the person's own playlists alone.
    init(keeps: Bool = true) {
        self.keeps = keeps
        playlists = keeps ? Vault.read() : []
        favorites = keeps ? Set(UserDefaults.standard.stringArray(forKey: "favorites") ?? []) : []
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
        if active?.id == p.id { active = nil; catalogue = Catalogue(); if let next = playlists.first { use(next) } }
    }
    func refresh() async {
        guard let p = active else { return }
        turn += 1; let mine = turn; loading = true; problem = nil
        do { let c = try await Provider(playlist: p).load(); if mine == turn { catalogue = c } } catch { if mine == turn { problem = error.localizedDescription } }
        if mine == turn { loading = false }
    }

    private func key(_ t: Title) -> String { "\(active?.id ?? "")/\(t.id)" }
    func isFavorite(_ t: Title) -> Bool { favorites.contains(key(t)) }
    func toggleFavorite(_ t: Title) { if favorites.remove(key(t)) == nil { favorites.insert(key(t)) }; if keeps { UserDefaults.standard.set(Array(favorites), forKey: "favorites") } }
}
