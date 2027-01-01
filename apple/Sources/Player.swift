import AetherEngine
import SwiftUI

extension View {
    /// Opens the player over the page.
    @ViewBuilder func watching(_ w: Binding<Watch?>) -> some View {
        #if os(macOS)
        overlay { if let now = w.wrappedValue { PlayerPage(watch: now) { w.wrappedValue = nil } } }.toolbar(w.wrappedValue == nil ? .automatic : .hidden, for: .windowToolbar)
        #else
        fullScreenCover(item: w) { now in PlayerPage(watch: now) { w.wrappedValue = nil } }
        #endif
    }
}

struct PlayerPage: View {
    @State var watch: Watch
    let close: () -> Void
    @EnvironmentObject var engine: AetherEngine
    @EnvironmentObject var store: Store
    @State private var problem: String?
    @State private var opening = true
    @State private var controls = true
    @State private var onNow: [String] = []
    @State private var touched = Date()
    @FocusState private var focused: Bool

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            AetherPlayerSurface(engine: engine).ignoresSafeArea()
            if opening && problem == nil { ProgressView().controlSize(.large) }
            if let problem { VStack(spacing: 14) { Text(problem).multilineTextAlignment(.center); Button("Try Again") { Task { await open() } } }.padding(30).background(.black.opacity(0.7), in: RoundedRectangle(cornerRadius: 18)) }
            #if !os(tvOS)
            Color.clear.contentShape(Rectangle()).onTapGesture { controls.toggle(); touched = .now }.allowsHitTesting(problem == nil)
            #endif
            if controls || problem != nil { bar }
        }
        .task(id: watch.address) { await open() }
        .task(id: touched) { try? await Task.sleep(for: .seconds(5)); if !Task.isCancelled { controls = false } }
        .onDisappear { engine.stop() }
        #if os(macOS) || os(tvOS)
        .focusable().focused($focused).onAppear { focused = true }
        .onExitCommand(perform: close)
        .onMoveCommand { d in
            controls = true; touched = .now
            switch d { case .up: step(1); case .down: step(-1); case .left: skip(-10); case .right: skip(30); default: break }
        }
        #endif
        #if os(tvOS)
        .onPlayPauseCommand { engine.togglePlayPause(); controls = true; touched = .now }
        #else
        .onKeyPress(.space) { engine.togglePlayPause(); return .handled }
        #endif
    }

    private var bar: some View {
        VStack {
            HStack(spacing: 14) {
                #if !os(tvOS)
                Button(action: close) { Image(systemName: "chevron.left") }.accessibilityLabel("Back")
                #endif
                VStack(alignment: .leading) { Text(watch.name).font(.headline); if !onNow.isEmpty { Text(onNow.count > 1 ? "\(onNow[0])  |  Next: \(onNow[1])" : onNow[0]).font(.subheadline).foregroundStyle(.secondary) } }
                Spacer()
            }
            Spacer()
            #if !os(tvOS)
            HStack(spacing: 28) {
                if watch.live { Button { step(-1) } label: { Image(systemName: "chevron.down") }.accessibilityLabel("Previous channel") } else { Button { skip(-10) } label: { Image(systemName: "gobackward.10") }.accessibilityLabel("Back 10 seconds") }
                Button { engine.togglePlayPause(); touched = .now } label: { Image(systemName: "playpause.fill").font(.title) }.accessibilityLabel("Play or pause")
                if watch.live { Button { step(1) } label: { Image(systemName: "chevron.up") }.accessibilityLabel("Next channel") } else { Button { skip(30) } label: { Image(systemName: "goforward.30") }.accessibilityLabel("Forward 30 seconds") }
                tracks
            }
            #endif
        }
        .buttonStyle(.plain).font(.title2).padding(24)
        .background(LinearGradient(colors: [.black.opacity(0.7), .clear, .black.opacity(0.7)], startPoint: .top, endPoint: .bottom).ignoresSafeArea().allowsHitTesting(false))
    }

    #if !os(tvOS)
    private var tracks: some View {
        Menu {
            Section("Sound") { ForEach(engine.audioTracks) { t in Button(t.name) { engine.selectAudioTrack(index: t.id) } } }
            Section("Subtitles") { Button("Off") { engine.clearSubtitle() }; ForEach(engine.subtitleTracks) { t in Button(t.name) { engine.selectSubtitleTrack(index: t.id) } } }
        } label: { Image(systemName: "captions.bubble") }.menuStyle(.button).fixedSize().accessibilityLabel("Sound and subtitles")
    }
    #endif

    private func open() async {
        opening = true; problem = nil; onNow = []
        do {
            try await engine.load(url: watch.address, options: LoadOptions(httpHeaders: ["User-Agent": "GhostCableTV"], isLive: watch.live))
            opening = false
        } catch is CancellationError { return } catch { if Task.isCancelled { return }; opening = false; problem = "This won't play. \(error.localizedDescription)"; controls = true }
        if watch.live, watch.list.indices.contains(watch.at) { let names = await store.provider?.onNow(watch.list[watch.at]) ?? []; if !Task.isCancelled { onNow = names } }
    }
    private func step(_ by: Int) {
        guard watch.live, !watch.list.isEmpty else { return }
        let at = (watch.at + by + watch.list.count) % watch.list.count; let t = watch.list[at]
        guard let a = t.address else { return }
        watch = Watch(name: t.name, address: a, live: true, list: watch.list, at: at); controls = true; touched = .now
    }
    private func skip(_ seconds: Double) { guard !watch.live else { return }; touched = .now; Task { await engine.seek(to: max(0, engine.clock.currentTime + seconds)) } }
}
