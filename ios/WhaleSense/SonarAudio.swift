import AVFoundation
import Foundation

// Yeapps Code. Collect one three-band block in memory and never write PCM to disk.
private final class Samples {
    private let lock = NSLock()
    private var storage = [Float](repeating: 0, count: Int(WSFrames) + 24_000)
    private var used = 0

    func receive(_ block: AVAudioPCMBuffer) {
        guard let input = block.floatChannelData?[0] else { return }
        lock.lock()
        defer { lock.unlock() }
        let size = min(storage.count - used, Int(block.frameLength))
        guard size > 0 else { return }
        storage.withUnsafeMutableBufferPointer { dest in
            dest.baseAddress!.advanced(by: used).update(from: input, count: size)
        }
        used += size
    }

    func read() -> (fraction: Double, complete: [Float]?) {
        lock.lock()
        defer { lock.unlock() }
        let fraction = Double(used) / Double(storage.count)
        return (fraction, used == storage.count ? storage : nil)
    }
}

enum SonarFailure: String, Error {
    case model = "EchoNet unavailable. Check the app build."
    case permission = "Allow microphone access in Settings."
    case route = "Use the built-in speaker and microphone."
    case format = "This audio route needs 48 kHz input."
    case timeout = "Microphone timed out."
    case weak = "Chirp unclear. Keep audio openings clear and volume steady."
    case quiet = "Set a low media volume first."
    case motion = "Motion sensing is unavailable."
}

@MainActor final class SonarAudio {
    private let session = AVAudioSession.sharedInstance()
    private var engine: AVAudioEngine?
    private var player: AVAudioPlayerNode?
    private var tapped = false
    private var active = false

    func prepare() throws {
        try session.setCategory(.playAndRecord, mode: .measurement, options: [.defaultToSpeaker])
        try session.setPreferredSampleRate(48_000)
        try session.setActive(true)
        active = true
        guard session.outputVolume > 0 else { throw SonarFailure.quiet }
        guard session.currentRoute.outputs.first?.portType == .builtInSpeaker,
              session.currentRoute.inputs.first?.portType == .builtInMic else {
            throw SonarFailure.route
        }
    }

    private func closeBlock() {
        player?.stop()
        if tapped { engine?.inputNode.removeTap(onBus: 0) }
        tapped = false
        engine?.stop()
        engine = nil
        player = nil
    }

    func close() {
        closeBlock()
        if active { try? session.setActive(false, options: .notifyOthersOnDeactivation) }
        active = false
    }

    // All engine ownership stays on the main actor. The tap only copies samples.
    @MainActor func measure(progress: (Double) -> Void) async throws -> [Float] {
        try Task.checkCancellation()
        guard session.currentRoute.outputs.first?.portType == .builtInSpeaker,
              session.currentRoute.inputs.first?.portType == .builtInMic else {
            throw SonarFailure.route
        }
        let graph = AVAudioEngine()
        let node = AVAudioPlayerNode()
        let input = graph.inputNode
        let format = input.outputFormat(forBus: 0)
        guard format.sampleRate == 48_000, format.channelCount > 0,
              format.commonFormat == .pcmFormatFloat32, !format.isInterleaved,
              let mono = AVAudioFormat(standardFormatWithSampleRate: 48_000, channels: 1),
              let tx = AVAudioPCMBuffer(pcmFormat: mono, frameCapacity: AVAudioFrameCount(WSFrames)),
              let output = tx.floatChannelData?[0] else { throw SonarFailure.format }
        tx.frameLength = tx.frameCapacity
        ws_make_signal(output)
        let buffer = Samples()
        engine = graph
        player = node
        defer { if engine === graph { closeBlock() } }
        graph.attach(node)
        graph.connect(node, to: graph.mainMixerNode, format: mono)
        input.installTap(onBus: 0, bufferSize: 1024, format: format) { block, _ in
            buffer.receive(block)
        }
        tapped = true
        graph.prepare()
        try graph.start()
        node.scheduleBuffer(tx, completionHandler: nil)
        node.play()
        for _ in 0..<150 {
            try await Task.sleep(nanoseconds: 50_000_000)
            try Task.checkCancellation()
            let sample = buffer.read()
            progress(sample.fraction)
            if let raw = sample.complete {
                closeBlock()
                let profile = try await Task.detached(priority: .userInitiated) { () throws -> [Float] in
                    var response = [Float](repeating: 0, count: Int(WSScanSize))
                    guard ws_scan(raw, Int32(raw.count), &response) == 1 else { throw SonarFailure.weak }
                    return response
                }.value
                try Task.checkCancellation()
                return profile
            }
        }
        throw SonarFailure.timeout
    }
}
