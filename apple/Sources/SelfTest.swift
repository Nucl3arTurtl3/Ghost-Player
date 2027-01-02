import AetherEngine
import Combine
import SwiftUI

/// Goes through the real app against the pretend provider in desktop/ci/provider.py, for the build machine: GHOST_SELF_TEST names the folder for
/// result.txt, GHOST_SELF_TEST_SERVER the provider. Nothing of it is kept.
enum SelfTest {
    static let folder = ProcessInfo.processInfo.environment["GHOST_SELF_TEST"]
    /// Opens the player page of Live TV, or closes it.
    static let open = PassthroughSubject<Watch?, Never>()
    /// Opens the page that hides or shows channels, or closes it.
    static let edit = PassthroughSubject<Bool, Never>()
    /// Opens the page of a movie, and its File Info.
    static let page = PassthroughSubject<Title?, Never>()
    static let file = PassthroughSubject<Bool, Never>()
    private static func picture(_ name: String) async {
        try? await Task.sleep(for: .seconds(3))
        #if os(macOS)
        let p = Process(); p.executableURL = URL(fileURLWithPath: "/usr/sbin/screencapture"); p.arguments = ["-x", "\(folder!)/\(name).png"]
        if (try? p.run()) != nil { while p.isRunning { try? await Task.sleep(for: .milliseconds(200)) } }
        #endif
    }

    @MainActor static func run(_ store: Store, _ engine: AetherEngine) async {
        var lines: [String] = []
        func say(_ s: String) { lines.append(s); try? lines.joined(separator: "\n").write(toFile: folder! + "/result.txt", atomically: true, encoding: .utf8) }
        func check(_ what: String, _ ok: Bool) throws { say((ok ? "ok   " : "FAIL ") + what); if !ok { throw Plain(what) } }
        /// The clock has to move: a picture that stands still isn't playing.
        func plays(_ what: String, _ url: URL?, live: Bool) async throws {
            guard let url else { throw Plain("no address: \(what)") }
            try await engine.load(url: url, options: LoadOptions(isLive: live))
            let from = engine.clock.currentTime
            for _ in 0..<60 where engine.clock.currentTime < from + 2 { try await Task.sleep(for: .milliseconds(500)) }
            try check("\(what) plays (\(from) to \(engine.clock.currentTime), \(engine.state))", engine.clock.currentTime >= from + 2)
        }
        do {
            try FileManager.default.createDirectory(atPath: folder!, withIntermediateDirectories: true)
            await picture("1-first")
            try check("the ghost on the first page", Look.ghost != nil)
            let server = ProcessInfo.processInfo.environment["GHOST_SELF_TEST_SERVER"] ?? "http://127.0.0.1:8765"
            var refused = false
            do { try await store.add(Playlist(name: "Bad", form: .xtream, address: server, user: "test", password: "wrong")) } catch { refused = true }
            try check("a wrong login is refused and not kept", refused && store.playlists.isEmpty)
            try await store.add(Playlist(name: "Test", form: .xtream, address: server, user: "test", password: "pass"))
            let all = store.catalogue.titles
            try check("channels, movies and shows: \(Kind.allCases.map { all[$0]?.count ?? 0 })", Kind.allCases.allSatisfy { !(all[$0] ?? []).isEmpty })
            let c = all[.live]![0]; store.toggleFavorite(c); try check("favorite", store.isFavorite(c))
            await picture("2-live")
            let cat = c.category; let other = all[.live]!.first { $0.category == cat && $0.id != c.id }!
            store.show(categories: [cat], false); let gone = !store.isShown(c); store.toggleShown(c); let alone = store.isShown(c) && !store.isShown(other); edit.send(true); await picture("2b-hide"); edit.send(false); store.showChannels(of: cat, true)
            try check("a category is hidden, one channel comes back alone, then all", gone && alone && store.isShown(other) && store.hidden.isEmpty)
            let news = #"[{"tag_name":"windows-v9.0.0","html_url":"https://github.com/a","draft":false,"prerelease":true},{"tag_name":"v1.9.0","html_url":"https://github.com/b","draft":false,"prerelease":false},{"tag_name":"v1.10.0","html_url":"https://github.com/c","draft":false,"prerelease":false}]"#
            try check("a newer version is noticed", try NewVersion.newest(in: Data(news.utf8), than: "1.9.0")?.version == "1.10.0" && NewVersion.newest(in: Data(news.utf8), than: "1.10.0") == nil)
            let live = all[.live]!; engine.stop()
            open.send(Watch(name: c.name, address: c.address!, live: true, list: live, at: 0))
            for _ in 0..<60 where engine.clock.currentTime < 3 { try await Task.sleep(for: .milliseconds(500)) }
            try check("the player page plays (\(engine.clock.currentTime), \(engine.state))", engine.clock.currentTime >= 3)
            await picture("3-player"); open.send(nil); try await Task.sleep(for: .seconds(1))
            try await plays("the channel \(c.name)", c.address, live: true)
            try await plays("another channel", all[.live]![1].address, live: true)
            try await plays("a movie", all[.movies]![0].address, live: false)
            let found = try await FileInfo.read(all[.movies]![0].address!); let facts = found.lines; try check("above Play: \(found.short)", found.short.prefix(3) == ["720p", "H.264", "Mono"]); let free = await store.provider!.streams(); try check("streams free: \(free ?? 0)", free == 3); try check("File Info: \(facts.map { "\($0.id) \($0.text)" })", ["Resolution", "Video", "Sound", "Size", "Length"].allSatisfy { k in facts.contains { $0.id == k } })
            page.send(all[.movies]![0]); try await Task.sleep(for: .seconds(2)); await picture("3b-movie"); file.send(true); await picture("3c-file"); file.send(false); page.send(nil); try await Task.sleep(for: .seconds(1))
            let e = try await store.provider!.episodes(of: all[.shows]![0]); try check("\(e.count) episodes", !e.isEmpty)
            try await plays("an episode", e[0].address, live: false)
            engine.stop()
            let m = M3U.read("#EXTM3U\n#EXTINF:-1 tvg-logo=\"http://x/a.png\" group-title=\"News, World\",One, Two\nhttp://x/1.ts\n#EXTINF:-1,Film\nhttp://x/movie/2.mkv\n")
            try check("an M3U list", m.titles[.live]?.first?.name == "One, Two" && m.titles[.live]?.first?.category == "News, World" && m.titles[.movies]?.count == 1)
            say("ALL OK")
        } catch { say("STOPPED: \(error.localizedDescription) \(error)") }
        await picture("4-last")
        exit(0)
    }
}
