import AetherEngine
import SwiftUI

/// What a movie's or episode's file says of itself. What it doesn't say is left out.
enum FileInfo {
    /// [short]: what matters most, for the row above Play.
    struct Facts { let lines: [Line]; let short: [String] }
    /// By address: each file is read once.
    @MainActor static var known: [URL: Facts] = [:]
    struct Line: Identifiable { let id: String; let text: String }

    /// Opens the beginning of the file and plays nothing. Its thread waits, so it gets one of its own.
    static func read(_ url: URL) async throws -> Facts {
        if let k = await known[url] { return k }
        let stop = ProbeCancellation()
        let size = await bytes(url)
        let p = try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (c: CheckedContinuation<SourceProbe, Error>) in
                DispatchQueue.global(qos: .userInitiated).async { c.resume(with: Result { try AetherEngine.probe(url: url, limits: .init(maxInputBytes: 32 << 20, timeBudget: 20), cancellation: stop) }) }
            }
        } onCancel: { stop.cancel() }
        let f = Facts(lines: lines(p, size), short: short(p, size))
        await MainActor.run { known[url] = f }
        return f
    }

    private static func short(_ p: SourceProbe, _ size: Int64?) -> [String] {
        let all = Dictionary(lines(p, size).map { ($0.id, $0.text) }) { a, _ in a }; let w = Int(p.videoWidth), h = Int(p.videoHeight)
        let sound = p.audioTracks.contains { $0.isAtmos } ? "Dolby Atmos" : channels(p.audioTracks.map(\.channels).max() ?? 0)
        return [h > 0 ? sizeName(w, h) : nil, all["HDR"], p.videoFrameRate.flatMap { $0 > 31 && $0 < 300 ? "\(Int($0.rounded())) fps" : nil }, all["Video"].map { $0.components(separatedBy: " (")[0] }, sound, all["Size"], all["Length"]].compactMap { $0 }
    }

    private static func bytes(_ url: URL) async -> Int64? {
        var r = URLRequest(url: url, timeoutInterval: 10); r.setValue("bytes=0-0", forHTTPHeaderField: "Range"); r.setValue("GhostCableTV", forHTTPHeaderField: "User-Agent")
        // Only the answer's head: a server that ignores the range would send the whole film.
        guard let (body, a) = try? await URLSession.shared.bytes(for: r) else { return nil }
        body.task.cancel()
        guard let h = a as? HTTPURLResponse, (200..<300).contains(h.statusCode) else { return nil }
        if h.statusCode == 206 { return h.value(forHTTPHeaderField: "Content-Range")?.split(separator: "/").last.flatMap { Int64($0) } }
        return h.expectedContentLength > 0 ? h.expectedContentLength : nil
    }

    private static func lines(_ p: SourceProbe, _ size: Int64?) -> [Line] {
        var out: [Line] = []
        func add(_ k: String, _ v: String?) { if let v, !v.isEmpty { out.append(Line(id: k, text: v)) } }
        func once(_ l: [String]) -> [String] { var seen = Set<String>(); return l.filter { !$0.isEmpty && seen.insert($0).inserted } }
        let w = Int(p.videoWidth), h = Int(p.videoHeight)
        if w > 0, h > 0 { add("Resolution", "\(w) × \(h)  (\(sizeName(w, h)))") }
        switch p.videoFormat { case .dolbyVision: add("HDR", "Dolby Vision"); case .hdr10, .hdr10Plus: add("HDR", "HDR10"); case .hlg: add("HDR", "HLG"); case .sdr: break }
        if let f = p.videoFrameRate, (5...300).contains(f) { add("Frame rate", abs(f - f.rounded()) < 0.005 ? "\(Int(f.rounded())) fps" : String(format: "%.2f fps", f)) }
        add("Video", p.videoCodecName.map(codec))
        add("Sound", once(p.audioTracks.map { t in [language(t.language), t.isAtmos ? "Dolby Atmos" : codec(t.codec), channels(t.channels)].compactMap { $0 }.joined(separator: ", ") }).joined(separator: "\n"))
        add("Subtitles", once(p.subtitleTracks.compactMap { language($0.language) }).joined(separator: ", "))
        if let size { add("Size", size >= 1_000_000_000 ? String(format: "%.1f GB", Double(size) / 1e9) : String(format: "%.0f MB", Double(size) / 1e6)) }
        let s = p.durationSeconds
        if s.isFinite, s >= 1 {
            let n = Int(s); add("Length", n >= 3600 ? String(format: "%d:%02d:%02d", n / 3600, n / 60 % 60, n % 60) : String(format: "%d:%02d", n / 60, n % 60))
            if let size { let rate = Double(size) * 8 / s; add("Bitrate", rate < 1e6 ? "\(Int(rate / 1000)) kbps" : String(format: "%.1f Mbps", rate / 1e6)) }
        }
        return out
    }

    /// As it is sold: a wide film of 1920×800 is 1080p.
    static func sizeName(_ w: Int, _ h: Int) -> String { switch max(h, w * 9 / 16) { case 4000...: "8K"; case 1900...: "4K"; case 1350...: "1440p"; case 1000...: "1080p"; case 680...: "720p"; default: "SD" } }
    private static func channels(_ n: Int) -> String? { switch n { case 1: "Mono"; case 2: "Stereo"; case 6: "5.1"; case 7: "6.1"; case 8: "7.1"; case 3...64: "\(n) ch"; default: nil } }
    private static func language(_ code: String?) -> String? {
        guard let c = code?.lowercased(), !c.isEmpty, !["und", "mis", "mul", "zxx"].contains(c) else { return nil }
        return Locale(identifier: "en").localizedString(forLanguageCode: c) ?? c
    }
    private static func codec(_ name: String) -> String {
        switch name.lowercased() {
        case "hevc", "h265": "H.265 (HEVC)"; case "h264": "H.264 (AVC)"; case "av1", "libdav1d": "AV1"; case "vp9": "VP9"; case "mpeg4": "MPEG-4"; case "mpeg2video": "MPEG-2"; case "vc1": "VC-1"
        case "aac": "AAC"; case "ac3": "Dolby Digital"; case "eac3": "Dolby Digital Plus"; case "truehd": "Dolby TrueHD"; case "dca", "dts": "DTS"; case "mp3", "mp3float": "MP3"; case "flac": "FLAC"; case "opus", "libopus": "Opus"
        default: name.uppercased()
        }
    }
}

struct FileSheet: View {
    struct Of: Identifiable { let name: String; let address: URL; var id: URL { address } }
    let of: Of
    @Environment(\.dismiss) private var dismiss
    @State private var lines: [FileInfo.Line]?
    @ViewBuilder private var close: some View {
        #if os(tvOS)
        Button("Close") { dismiss() }
        #else
        Button("Close") { dismiss() }.keyboardShortcut(.cancelAction)
        #endif
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            Text(of.name).font(.title2.bold())
            if let lines {
                if lines.isEmpty { Text("The file couldn't be read.").foregroundStyle(.secondary) }
                Grid(alignment: .topLeading, horizontalSpacing: 24, verticalSpacing: 9) { ForEach(lines) { l in GridRow { Text(l.id).foregroundStyle(.secondary); Text(l.text) } } }
            } else { HStack(spacing: 10) { ProgressView(); Text("Reading the file…").foregroundStyle(.secondary) } }
            Spacer(minLength: 0)
            HStack { Spacer(); close }
        }
        .padding(24)
        #if os(macOS)
        .frame(width: 480).frame(minHeight: 340)
        #endif
        .background(Look.back.ignoresSafeArea())
        .task { let l = (try? await FileInfo.read(of.address))?.lines ?? []; if !Task.isCancelled { lines = l } }
    }
}

struct MoviePage: View {
    let movie: Title
    @EnvironmentObject var store: Store
    @State private var watch: Watch?
    @State private var file: FileSheet.Of?
    @State private var short: [String] = []
    var body: some View {
        ScrollView {
            HStack(alignment: .top, spacing: 28) {
                Card(title: movie).frame(width: Size.poster * 1.4)
                VStack(alignment: .leading, spacing: 18) {
                    Text(movie.name).font(.largeTitle.bold())
                    // Its place is kept while it's empty: Play mustn't move under the mouse.
                    HStack(spacing: 7) { ForEach(short, id: \.self) { Text($0).font(.callout.weight(.semibold)).lineLimit(1).fixedSize().padding(.horizontal, 10).padding(.vertical, 4).overlay(Capsule().strokeBorder(.tint.opacity(0.6))) } }.frame(minHeight: 26)
                    if let a = movie.address {
                        Button("Play", systemImage: "play.fill") { watch = Watch(name: movie.name, address: a, live: false) }.buttonStyle(.borderedProminent)
                        Button("File Info", systemImage: "info.circle") { file = FileSheet.Of(name: movie.name, address: a) }
                    } else { Text("The playlist has no link for this movie.").foregroundStyle(.orange) }
                    Button(store.isFavorite(movie) ? "Remove from Favorites" : "Add to Favorites", systemImage: "star") { store.toggleFavorite(movie) }
                }
                Spacer(minLength: 0)
            }.padding(Size.gap * 1.5)
        }
        .navigationTitle(movie.name).ownBackground()
        .sheet(item: $file) { FileSheet(of: $0) }
        // Read by itself only when the login has streams to spare, and never while something plays: Play must not find it in use.
        .task(id: "\(watch == nil)\(file == nil)") {
            guard watch == nil, file == nil, let a = movie.address else { return }
            if let k = FileInfo.known[a] { short = k.short; return }
            guard let n = await store.provider?.streams(), n >= 2, !Task.isCancelled else { return }
            if let f = try? await FileInfo.read(a), !Task.isCancelled { short = f.short }
        }
        .onReceive(SelfTest.file) { file = $0 ? movie.address.map { FileSheet.Of(name: movie.name, address: $0) } : nil }
        .watching($watch)
    }
}
