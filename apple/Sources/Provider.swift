import Foundation

enum Kind: String, Codable, CaseIterable, Identifiable {
    case live, movies, shows
    var id: String { rawValue }
    var title: String { switch self { case .live: "Live TV"; case .movies: "Movies"; case .shows: "TV Shows" } }
    var icon: String { switch self { case .live: "tv"; case .movies: "film"; case .shows: "rectangle.stack" } }
}

struct Category: Identifiable, Hashable { let id: String; let name: String }

/// A channel, a movie or a show. A show has no address of its own, only its episodes do.
struct Title: Identifiable, Hashable {
    let id: String; let name: String; let kind: Kind; let category: String; let picture: URL?; let address: URL?
}
struct Episode: Identifiable, Hashable { let id: String; let season: Int; let number: Int; let name: String; let address: URL }

struct Playlist: Codable, Identifiable, Hashable {
    enum Form: String, Codable { case xtream, m3u }
    var id = UUID().uuidString
    var name: String; var form: Form; var address: String; var user = ""; var password = ""
}

struct Plain: LocalizedError { let text: String; init(_ t: String) { text = t }; var errorDescription: String? { text } }

/// Everything a playlist has, as its provider gives it.
struct Catalogue { var categories: [Kind: [Category]] = [:]; var titles: [Kind: [Title]] = [:] }

struct Provider {
    let playlist: Playlist
    private static let web: URLSession = {
        let c = URLSessionConfiguration.default; c.timeoutIntervalForRequest = 30; c.timeoutIntervalForResource = 300
        c.httpAdditionalHeaders = ["User-Agent": "GhostCableTV"]
        return URLSession(configuration: c)
    }()

    private func fetch(_ url: URL) async throws -> Data {
        let (data, answer) = try await Self.web.data(from: url)
        let code = (answer as? HTTPURLResponse)?.statusCode ?? 200
        guard (200..<300).contains(code) else { throw Plain(code == 401 || code == 403 ? "The provider refused the login." : "The provider answered with error \(code).") }
        return data
    }

    func load() async throws -> Catalogue { playlist.form == .xtream ? try await xtream() : try await m3u() }

    // MARK: Xtream Codes

    private func base() throws -> URLComponents {
        var t = playlist.address.trimmingCharacters(in: .whitespacesAndNewlines)
        if !t.contains("://") { t = "http://" + t }
        guard var c = URLComponents(string: t), c.host != nil else { throw Plain("That address isn't right. It looks like http://example.com:8080") }
        c.query = nil
        if let cut = c.path.range(of: "/player_api.php") ?? c.path.range(of: "/get.php") { c.path = String(c.path[..<cut.lowerBound]) }
        while c.path.hasSuffix("/") { c.path.removeLast() }
        return c
    }
    private func ask(_ action: String?, _ more: [String: String] = [:]) async throws -> Any {
        var c = try base(); c.path += "/player_api.php"
        c.queryItems = [.init(name: "username", value: playlist.user), .init(name: "password", value: playlist.password)]
            + (action.map { [.init(name: "action", value: $0)] } ?? []) + more.map { .init(name: $0.key, value: $0.value) }
        c.percentEncodedQuery = c.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        guard let url = c.url else { throw Plain("That address isn't right.") }
        do { return try JSONSerialization.jsonObject(with: try await fetch(url), options: [.fragmentsAllowed]) }
        catch let e as Plain { throw e } catch let e as URLError { throw e } catch { throw Plain("The provider sent something this app can't read.") }
    }
    private func stream(_ folder: String, _ id: String, _ end: String) throws -> URL? {
        var c = try base(); c.path += "/\(folder)/\(playlist.user)/\(playlist.password)/\(id).\(end)"
        return c.url
    }
    /// Providers send the same value as a number or as text.
    private static func text(_ v: Any?) -> String { if let s = v as? String { s } else if let n = v as? NSNumber { n.stringValue } else { "" } }
    private static func rows(_ v: Any) -> [[String: Any]] { v as? [[String: Any]] ?? [] }

    private func xtream() async throws -> Catalogue {
        let hello = try await ask(nil) as? [String: Any]
        guard let user = hello?["user_info"] as? [String: Any], Self.text(user["auth"]) != "0" else { throw Plain("The provider refused the login. Check the username and password.") }
        var out = Catalogue()
        for (kind, cats, list) in [(Kind.live, "get_live_categories", "get_live_streams"), (.movies, "get_vod_categories", "get_vod_streams"), (.shows, "get_series_categories", "get_series")] {
            // Without channels there is nothing to show; a provider without movies or shows is fine.
            do {
                async let c = ask(cats); async let l = ask(list)
                let (groups, found) = try await (Self.rows(c), Self.rows(l))
                out.categories[kind] = groups.map { Category(id: Self.text($0["category_id"]), name: Self.text($0["category_name"])) }
                out.titles[kind] = try found.compactMap { r in
                    let id = Self.text(r[kind == .shows ? "series_id" : "stream_id"]); if id.isEmpty { return nil }
                    let end = Self.text(r["container_extension"])
                    let address = switch kind { case .live: try stream("live", id, "ts"); case .movies: try stream("movie", id, end.isEmpty ? "mp4" : end); case .shows: URL?.none }
                    return Title(id: "\(kind.rawValue).\(id)", name: Self.text(r["name"]), kind: kind, category: Self.text(r["category_id"]), picture: URL(string: Self.text(r[kind == .shows ? "cover" : "stream_icon"])), address: address)
                }
            } catch { if kind == .live { throw error } }
        }
        return out
    }

    func episodes(of show: Title) async throws -> [Episode] {
        let all = (try await ask("get_series_info", ["series_id": String(show.id.dropFirst("shows.".count))]) as? [String: Any])?["episodes"]
        // By season, or as a plain list of seasons.
        let seasons: [(Int, [[String: Any]])] = (all as? [String: Any])?.map { (Int($0.key) ?? 0, Self.rows($0.value)) } ?? (all as? [Any])?.enumerated().map { ($0.offset + 1, Self.rows($0.element)) } ?? []
        return try seasons.flatMap { s, list in try list.compactMap { e -> Episode? in
            let end = Self.text(e["container_extension"]); let id = Self.text(e["id"])
            guard !id.isEmpty, let url = try stream("series", id, end.isEmpty ? "mp4" : end) else { return nil }
            return Episode(id: id, season: s, number: Int(Self.text(e["episode_num"])) ?? 0, name: Self.text(e["title"]), address: url)
        } }.sorted { ($0.season, $0.number) < ($1.season, $1.number) }
    }

    /// How many streams the login may have at once and still has free; nil when the provider doesn't say.
    func streams() async -> Int? {
        guard playlist.form == .xtream, let u = (try? await ask(nil) as? [String: Any])?["user_info"] as? [String: Any], let most = Int(Self.text(u["max_connections"])), most > 0 else { return nil }
        return most - (Int(Self.text(u["active_cons"])) ?? 0)
    }

    /// What is on now and next, by name, from the provider's short guide.
    func onNow(_ channel: Title) async -> [String] {
        guard playlist.form == .xtream, let r = try? await ask("get_short_epg", ["stream_id": String(channel.id.dropFirst("live.".count)), "limit": "2"]) as? [String: Any] else { return [] }
        return Self.rows(r["epg_listings"] ?? []).compactMap { Data(base64Encoded: Self.text($0["title"])).flatMap { String(data: $0, encoding: .utf8) } }
    }

    // MARK: M3U

    private func m3u() async throws -> Catalogue {
        guard let url = URL(string: playlist.address.trimmingCharacters(in: .whitespacesAndNewlines)), url.scheme != nil else { throw Plain("That link isn't right. It starts with http:// or https://") }
        let data = try await fetch(url)
        let out = M3U.read(String(decoding: data, as: UTF8.self))
        if out.titles.values.allSatisfy(\.isEmpty) { throw Plain("There are no channels in that playlist.") }
        return out
    }
}

enum M3U {
    static func read(_ text: String) -> Catalogue {
        var out = Catalogue(); var groups: [Kind: [String]] = [:]; var seen: [Kind: Set<String>] = [:]
        var name = "", group = "", logo = "", n = 0
        func value(_ key: String, in line: Substring) -> String {
            guard let at = line.range(of: key + "=\"") else { return "" }
            return String(line[at.upperBound...].prefix { $0 != "\"" })
        }
        for raw in text.split(whereSeparator: \.isNewline) {
            let line = raw.drop { $0 == " " || $0 == "\u{FEFF}" }
            if line.hasPrefix("#EXTINF") {
                group = value("group-title", in: line); logo = value("tvg-logo", in: line)
                // The name is after the first comma outside quotes.
                var quoted = false; var at = line.startIndex
                while at < line.endIndex { if line[at] == "\"" { quoted.toggle() } else if line[at] == ",", !quoted { break }; at = line.index(after: at) }
                name = at < line.endIndex ? line[line.index(after: at)...].trimmingCharacters(in: .whitespaces) : value("tvg-name", in: line)
            } else if line.hasPrefix("#EXTGRP:") { if group.isEmpty { group = String(line.dropFirst(8)) } }
            else if !line.hasPrefix("#"), let url = URL(string: line.trimmingCharacters(in: .whitespaces)), url.scheme != nil {
                let kind: Kind = url.path.contains("/movie/") || url.path.contains("/series/") || ["mp4", "mkv", "avi"].contains(url.pathExtension.lowercased()) ? .movies : .live
                let g = group.isEmpty ? "Other" : group; n += 1
                if seen[kind, default: []].insert(g).inserted { groups[kind, default: []].append(g) }
                out.titles[kind, default: []].append(Title(id: "\(kind.rawValue).\(n)", name: name.isEmpty ? url.lastPathComponent : name, kind: kind, category: g, picture: URL(string: logo), address: url))
                name = ""; group = ""; logo = ""
            }
        }
        for (k, g) in groups { out.categories[k] = g.map { Category(id: $0, name: $0) } }
        return out
    }
}
