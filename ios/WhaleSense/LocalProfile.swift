import Foundation

// Yeapps Code. Save summaries and a calibrated reference locally, without audio.
struct EchoSummary: Codable, Identifiable {
    let id: UUID
    let date: Date
    let range: Float?
    let status: String
}

struct LocalProfile: Codable {
    var reference: [Float] = []
    var history: [EchoSummary] = []
    var night = false
    var alerts = true

    private static func location() throws -> URL {
        var dir = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                               appropriateFor: nil, create: true)
            .appendingPathComponent("WhaleSense", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try dir.setResourceValues(values)
        return dir.appendingPathComponent("profile.plist")
    }

    static func load() -> LocalProfile {
        guard let data = try? Data(contentsOf: location()),
              var saved = try? PropertyListDecoder().decode(LocalProfile.self, from: data) else {
            return LocalProfile()
        }
        let r = saved.reference
        if r.count != Int(WSReferenceSize) || !r.allSatisfy({ $0.isFinite }) ||
            r.suffix(Int(WSBins)*3).contains(where: { $0 <= 0 }) {
            saved.reference.removeAll()
        }
        saved.history = Array(saved.history.prefix(50))
        return saved
    }

    func save() throws {
        let encoder = PropertyListEncoder()
        encoder.outputFormat = .binary
        try encoder.encode(self).write(to: Self.location(), options: [.atomic, .completeFileProtection])
    }
}
