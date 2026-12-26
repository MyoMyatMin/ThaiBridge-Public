import Foundation

@main
struct KeywordSmoke {
    static func main() throws {
        let args = Array(CommandLine.arguments.dropFirst())
        guard args.count == 3 else {
            throw BridgeError("Provide the Edge export, verifier directory and existing B5 public-fixture directory.")
        }
        let model = URL(fileURLWithPath: args[0])
        let verifiers = URL(fileURLWithPath: args[1])
        let fixtures = URL(fileURLWithPath: args[2])
        try EdgeModel.verify(model)
        let speech = try Data(contentsOf: fixtures.appendingPathComponent("speech.pcm"))
        let silence = Data(repeating: 0, count: 32_000)
        let keywords = "Danielle Lantagne = ดานีเอล ลันทาญ | แดเนียล แลนเทน\nKalilux Satellite = คาลิลักซ์ แซทเทิลไลต์"
        let plain: String
        let plainSilence: String
        do {
            let decoder = try EdgeDecoder(directory: model)
            plain = try decoder.decode(speech)
            plainSilence = try decoder.decode(silence)
        }
        let failure = try? EdgeDecoder(directory: model, keywordList: keywords, verifierDirectory: fixtures)
        precondition(failure == nil, "Missing verifiers must reject keyword setup.")
        let decoder = try EdgeDecoder(directory: model, keywordList: keywords, verifierDirectory: verifiers)
        let enhanced = try decoder.recognize(speech)
        let quiet = try decoder.recognize(silence)
        precondition(!plain.isEmpty && enhanced.original == plain, "Base transcript parity failed.")
        precondition(quiet.original == plainSilence && quiet.boosted == nil, "Silence produced a keyword hit.")
        precondition(!(enhanced.boosted ?? "").contains("Kalilux Satellite"), "Unspoken distractor was inserted.")
        if enhanced.boosted?.contains("Danielle Lantagne") == true {
            print("PASS: exact base parity, acoustic name boost, silence, unspoken distractor, missing verifiers.")
        } else {
            print("PASS: exact base parity, silence, unspoken distractor, missing verifiers. No name boost observed.")
        }
    }
}
