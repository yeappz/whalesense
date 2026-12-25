import AVFoundation
import CoreMotion
import SwiftUI
import UIKit

private actor EchoNetWorker {
    private let network = WSEchoNet()

    func prepare() throws {
        guard network.prepare() else { throw SonarFailure.model }
    }

    func range(_ scan: [Float], reference: [Float]) throws -> Float {
        try Task.checkCancellation()
        guard scan.count == Int(WSScanSize), reference.count == Int(WSReferenceSize) else {
            throw SonarFailure.model
        }
        let x = scan.withUnsafeBufferPointer { Data(buffer: $0) }
        let ref = reference.withUnsafeBufferPointer { Data(buffer: $0) }
        guard let answer = network.estimate(scan: x, reference: ref), answer.floatValue.isFinite else {
            throw SonarFailure.model
        }
        return answer.floatValue
    }
}

// Yeapps Code. A bearing describes the phone's pose only.
@MainActor final class ScannerState: ObservableObject {
    @Published private(set) var running = false
    @Published private(set) var status = "Ready"
    @Published private(set) var tip = "Set the volume low. Chirps may be audible."
    @Published private(set) var fraction: Double = 0
    @Published private(set) var range: Float?
    @Published private(set) var local = LocalProfile.load()
    @Published private(set) var writeError = false
    @Published private(set) var collected = 0
    @Published private(set) var modelStatus = "Idle"
    private let echoNet = EchoNetWorker()
    private let audio = SonarAudio()
    private let motion = CMMotionManager()
    private var job: Task<Void, Never>?
    private var views: [Float] = []
    private var headings: [Double] = []
    private var previous: (Float, Double)?
    private var changed = 0
    private var generation = 0
    var calibrated: Bool { !local.reference.isEmpty }

    func start() {
        guard !running else { return }
        running = true
        status = "Starting"
        tip = "Keep the speaker and mic clear."
        range = nil
        generation += 1
        let run = generation
        job = Task { [weak self] in
            guard let self else { return }
            do {
                let allowed = await withCheckedContinuation { continuation in
                    AVAudioApplication.requestRecordPermission { continuation.resume(returning: $0) }
                }
                try Task.checkCancellation()
                guard allowed else { throw SonarFailure.permission }
                guard motion.isDeviceMotionAvailable else { throw SonarFailure.motion }
                try await echoNet.prepare()
                try Task.checkCancellation()
                modelStatus = "Ready"
                try audio.prepare()
                motion.deviceMotionUpdateInterval = 0.04
                motion.startDeviceMotionUpdates(using: .xArbitraryZVertical)
                UIApplication.shared.isIdleTimerDisabled = true
                try await Task.sleep(nanoseconds: 350_000_000)
                while !Task.isCancelled {
                    guard let initial = motion.deviceMotion?.attitude else { throw SonarFailure.motion }
                    let yaw = initial.yaw
                    status = calibrated ? "Listening" : "Learning \(collected)/8"
                    tip = "Hold still for this reading."
                    range = nil
                    fraction = 0
                    let sample = try await audio.measure { value in self.fraction = value }
                    try Task.checkCancellation()
                    guard let final = motion.deviceMotion?.attitude else { throw SonarFailure.motion }
                    if arc(final.yaw,yaw) > 15 || arc(final.pitch,initial.pitch) > 15 ||
                        arc(final.roll,initial.roll) > 15 {
                        previous = nil
                        status = "Phone moved"
                        tip = "Hold still until the sweep finishes."
                    } else {
                        try await process(sample, yaw)
                    }
                    fraction = 0
                    try await Task.sleep(nanoseconds: 2_500_000_000)
                }
            } catch {
                guard generation == run else { return }
                let reason = (error as? SonarFailure)?.rawValue ?? "Audio interrupted. Try again."
                if (error as? SonarFailure) == .model { modelStatus = "Unavailable" }
                stop(reason)
            }
        }
    }

    func stop(_ message: String = "Stopped") {
        guard running else { return }
        generation += 1
        job?.cancel()
        job = nil
        audio.close()
        motion.stopDeviceMotionUpdates()
        UIApplication.shared.isIdleTimerDisabled = false
        running = false
        previous = nil
        fraction = 0
        views.removeAll()
        headings.removeAll()
        collected = 0
        changed = 0
        status = message
        tip = "Readings are available in History."
    }

    private func arc(_ a: Double, _ b: Double) -> Double {
        abs(atan2(sin(a-b),cos(a-b))) * 180 / .pi
    }

    private func process(_ profile: [Float], _ yaw: Double) async throws {
        if !calibrated {
            if headings.allSatisfy({ arc($0,yaw) >= 25 }) {
                headings.append(yaw)
                views.append(contentsOf: profile.prefix(Int(WSProfileSize)))
                collected = headings.count
            }
            if collected == Int(WSViews) {
                var ref = [Float](repeating: 0, count: Int(WSReferenceSize))
                ws_reference(views, &ref)
                local.reference = ref
                persist()
                views.removeAll()
                headings.removeAll()
                status = "Calibrated"
                tip = "Point the phone and hold still."
            } else {
                status = "Learning \(collected)/8"
                tip = "Turn about 40° to a new view now, then hold still."
            }
            return
        }
        let m = try await echoNet.range(profile, reference: local.reference)
        try Task.checkCancellation()
        modelStatus = m > 0 ? "Supported" : "Unconfirmed"
        if m < 0 {
            previous = nil
            changed += 1
            if changed >= 2 {
                clearCalibration()
                status = "Learning again"
            } else { status = "Signal changed" }
            tip = "Keep the volume and grip steady."
            return
        }
        changed = 0
        if m > 0 {
            if let (last,h) = previous, abs(last-m) <= 0.15, arc(h,yaw) < 25 {
                range = (last+m)/2
                status = "Repeated echo"
                tip = "Approximate range. Direction unknown."
                if local.alerts { UINotificationFeedbackGenerator().notificationOccurred(.warning) }
            } else {
                range = m
                status = "Possible echo"
                tip = "Hold still to check again."
            }
            previous = (m,yaw)
        } else {
            previous = nil
            status = "No clear echo"
            tip = "An obstacle may still be present."
        }
        local.history.insert(EchoSummary(id: UUID(), date: Date(), range: range, status: status), at: 0)
        local.history = Array(local.history.prefix(50))
        persist()
    }

    func toggleNight() { local.night.toggle(); persist() }
    func toggleAlerts() { local.alerts.toggle(); persist() }
    func clearHistory() { local.history = []; persist() }
    func clearCalibration() {
        local.reference = []
        headings.removeAll()
        views.removeAll()
        collected = 0
        changed = 0
        range = nil
        previous = nil
        status = "Ready"
        tip = "Turn between readings to learn eight views."
        persist()
    }
    private func persist() {
        do { try local.save(); writeError = false } catch { writeError = true }
    }
}
