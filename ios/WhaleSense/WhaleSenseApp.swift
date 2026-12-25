import SwiftUI
import AVFoundation
import Combine

@main
@MainActor
struct WhaleSenseApp: App {
    @StateObject private var state = ScannerState()
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            SonarHome(state: state)
                .preferredColorScheme(state.local.night ? .dark : .light)
                .onChange(of: phase) { _, current in
                    if current == .background { state.stop() }
                }
                .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.interruptionNotification)) { _ in
                    state.stop("Audio interrupted")
                }
                .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.routeChangeNotification)) { note in
                    guard let raw = note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt,
                          let change = AVAudioSession.RouteChangeReason(rawValue: raw) else { return }
                    if change == .oldDeviceUnavailable || change == .newDeviceAvailable {
                        state.stop("Audio route changed")
                    }
                }
        }
    }
}

private enum Panel: String, Identifiable, CaseIterable {
    case home = "Sonar Scan", signals = "Signals", alerts = "Alerts", history = "Analytics & History"
    case profile = "Profile", settings = "Settings", system = "System Status"
    var id: String { rawValue }
    var symbol: String {
        switch self {
        case .home: return "scope"
        case .signals: return "wave.3.right"
        case .alerts: return "bell"
        case .history: return "waveform.path.ecg"
        case .profile: return "person"
        case .settings: return "gearshape"
        case .system: return "heart.text.square"
        }
    }
    var tint: Color {
        switch self {
        case .home: return .indigo
        case .signals: return .teal
        case .alerts: return .pink
        case .history: return .purple
        case .profile: return .orange
        case .settings: return .blue
        case .system: return .secondary
        }
    }
}

private struct Scope: View {
    let progress: Double
    let range: Float?
    var body: some View {
        ZStack {
            ForEach(1...6, id: \.self) { n in
                Circle().stroke(Color.indigo.opacity(0.18), lineWidth: 1)
                    .scaleEffect(CGFloat(n)/6)
            }
            Circle().trim(from: 0, to: CGFloat(progress))
                .stroke(Color.indigo, style: StrokeStyle(lineWidth: 4, lineCap: .round))
                .rotationEffect(.degrees(-90))
            if let range {
                Circle().stroke(Color.teal, lineWidth: 3)
                    .scaleEffect(min(1,CGFloat(range)/3))
            }
            Image(systemName: "iphone").font(.title2).foregroundStyle(.indigo)
                .padding(9).background(.background, in: Circle())
        }
        .aspectRatio(1, contentMode: .fit)
        .accessibilityHidden(true)
    }
}

@MainActor
private struct SonarHome: View {
    @ObservedObject var state: ScannerState
    @State private var menu = false
    @State private var panel: Panel?
    @Environment(\.accessibilityReduceMotion) private var reduced
    private var surface: Color { Color(uiColor: .secondarySystemGroupedBackground) }

    var body: some View {
        ZStack(alignment: .leading) {
            Color(uiColor: .systemGroupedBackground).ignoresSafeArea()
            VStack(spacing: 0) {
                HStack {
                    Button { menu = true } label: {
                        Image(systemName: "line.3.horizontal").frame(width: 48, height: 48)
                    }.accessibilityLabel("Menu")
                    Text("Sonar Scan").font(.headline)
                    Spacer()
                    Image(systemName: "water.waves").foregroundStyle(.indigo)
                    Text("WhaleSense").font(.subheadline.weight(.medium))
                }.padding(.trailing).foregroundStyle(.primary)
                ScrollView {
                    VStack(spacing: 15) {
                        Text(state.status).font(.title2.bold()).multilineTextAlignment(.center)
                            .accessibilityAddTraits(.updatesFrequently)
                        if let metres = state.range {
                            Text(String(format: "%.2f m", metres))
                                .font(.system(.largeTitle, design: .rounded).bold()).monospacedDigit()
                        }
                        Scope(progress: state.fraction, range: state.range)
                            .frame(maxWidth: 345).padding(7)
                        HStack {
                            Label("0.5–3 m", systemImage: "circle.dotted")
                            Spacer()
                            Text(state.calibrated ? "Calibrated" : "Setup \(state.collected)/8")
                        }.font(.footnote.weight(.medium)).foregroundStyle(.secondary)
                        Text(state.tip).frame(maxWidth: .infinity, alignment: .leading)
                            .padding().background(surface, in: RoundedRectangle(cornerRadius: 18))
                        if state.writeError { Text("Could not save locally.").foregroundStyle(.red) }
                        Text("Experimental. Never rely on a reading for safe passage.")
                            .font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
                    }.padding()
                }
                Button {
                    if state.running { state.stop() } else { state.start() }
                } label: {
                    Label(state.running ? "Stop" : "Start", systemImage: state.running ? "stop.fill" : "play.fill")
                        .font(.headline).frame(maxWidth: .infinity).padding(.vertical, 9)
                }.buttonStyle(.borderedProminent).tint(state.running ? .red : .indigo)
                    .controlSize(.large).padding()
            }.accessibilityHidden(menu)
            if menu {
                Color.black.opacity(0.28).ignoresSafeArea().onTapGesture { menu = false }
                    .accessibilityHidden(true)
                ScrollView {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Image(systemName: "water.waves").font(.title2).foregroundStyle(.indigo)
                            VStack(alignment: .leading) {
                                Text("WhaleSense").font(.headline)
                                Text("On this device").font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Button { menu = false } label: {
                                Image(systemName: "xmark").frame(width: 44, height: 44)
                            }.accessibilityLabel("Close menu")
                        }.padding(.vertical, 10)
                        Divider()
                        Text("MODULES").font(.caption.weight(.medium)).foregroundStyle(.secondary).padding(.vertical)
                        ForEach(Panel.allCases) { item in
                            if item == .profile { Divider().padding(.vertical, 12) }
                            Button {
                                menu = false
                                if item != .home { panel = item }
                            } label: {
                                HStack {
                                    Image(systemName: item.symbol).foregroundStyle(.white)
                                        .frame(width: 34, height: 34).background(item.tint, in: RoundedRectangle(cornerRadius: 10))
                                    Text(item.rawValue).multilineTextAlignment(.leading)
                                    Spacer()
                                }.foregroundStyle(item == .home ? Color.white : Color.primary)
                                    .padding(9).background(item == .home ? Color.indigo : Color.clear,
                                                            in: RoundedRectangle(cornerRadius: 14))
                            }
                        }
                    }.padding()
                }.frame(maxWidth: 320).background(surface).transition(.move(edge: .leading))
                    .accessibilityAction(.escape) { menu = false }
            }
        }
        .animation(reduced ? nil : .easeOut(duration: 0.2), value: menu)
        .sheet(item: $panel) { item in
            NavigationStack {
                List { contents(item) }
                    .navigationTitle(item.rawValue).navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { panel = nil } } }
            }
        }
    }

    @ViewBuilder private func contents(_ item: Panel) -> some View {
        switch item {
        case .home: EmptyView()
        case .signals:
            LabeledContent("Status", value: state.status)
            LabeledContent("Bands", value: "12–16, 16–20, 18–21 kHz")
            LabeledContent("Chirps per band", value: "12")
            Text("The outer arc shows scan progress. A complete inner ring estimates range in any direction.")
        case .alerts:
            Toggle("Vibrate on repeated echoes", isOn: Binding(get: { state.local.alerts },
                set: { enabled in if enabled != state.local.alerts { state.toggleAlerts() } }))
        case .history:
            if state.local.history.isEmpty { Text("No readings saved") }
            ForEach(state.local.history) { item in
                VStack(alignment: .leading) {
                    Text(item.status)
                    if let range = item.range { Text(String(format: "%.2f m", range)).bold() }
                    Text(item.date.formatted()).font(.caption).foregroundStyle(.secondary)
                }
            }
            if !state.local.history.isEmpty {
                Button("Clear history", role: .destructive) { state.clearHistory() }
            }
        case .profile:
            Text(state.calibrated ? "Calibration saved on this phone." : "Hold still during each reading. Turn between readings until eight views are saved.")
            Button("Reset calibration", role: .destructive) { state.clearCalibration() }
                .disabled(state.running || !state.calibrated)
        case .settings:
            Toggle("Night mode", isOn: Binding(get: { state.local.night },
                set: { enabled in if enabled != state.local.night { state.toggleNight() } }))
        case .system:
            LabeledContent("Audio", value: state.running ? "Active" : "Idle")
            LabeledContent("EchoNet WS98", value: state.modelStatus)
            LabeledContent("Storage", value: state.writeError ? "Save failed" : "Local")
            LabeledContent("Network", value: "Offline")
        }
    }
}
