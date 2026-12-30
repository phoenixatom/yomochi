import CryptoKit
import XCTest
@testable import Yomochi

/// The same vectors as the Kobo side, in internal/remote/remote_test.go.
final class MailboxTests: XCTestCase {
    func testKeys() throws {
        let link = try XCTUnwrap(LinkCode("0123-4567-89ab-cdef-ghjf"))
        XCTAssertEqual(link.box, "06504da6d8253c12d443e055b449ccc4")
        XCTAssertEqual(link.token, "dheVv82a3VFEXjHbc5whRj9pzfJF98jXSOnE4QaWJ9s")
        XCTAssertEqual(link.key.withUnsafeBytes { $0.map { String(format: "%02x", $0) }.joined() },
                       "8869c0615534b6afe7f5fb606471dadbd71d30afdfe3607b15021f0c078e82db")
        XCTAssertEqual(link.formatted, "0123-4567-89AB-CDEF-GHJF")
    }

    func testCodes() {
        XCTAssertEqual(LinkCode("oOiI-lL00-0000-0000-000b")?.value, "0011110000000000000B")
        for bad in ["", "0123-4567-89AB-CDEF-GHJ", "0123-4567-89AB-CDEF-GHJK", "1123-4567-89AB-CDEF-GHJF"] {
            XCTAssertNil(LinkCode(bad), bad)
        }
        XCTAssertEqual(LinkCode.format("0123456"), "0123-456")
    }

    /// Sizes around the edges of a chunk, opened the way the Kobo does.
    func testEncrypt() throws {
        let key = SymmetricKey(size: .bits256), name = "Brontë – Jane Eyre.epub"
        let head = try JSONEncoder().encode(["name": name]).count + 2
        for size in [0, 10, 1 << 20 - head - 1, (1 << 20) - head, (1 << 20) - head + 1, 2 * (1 << 20) - head, 2_500_000] {
            let book = Data((0..<size).map { UInt8(truncatingIfNeeded: $0 &* 31) })
            let dir = FileManager.default.temporaryDirectory
            let input = dir.appending(path: "in"), output = dir.appending(path: "out")
            try book.write(to: input)
            try Mailbox.encrypt(input, as: name, key: key, to: output)

            let sealed = try Data(contentsOf: output)
            XCTAssertEqual(sealed.prefix(4), Data("YOM1".utf8))
            let fileKey = HKDF<SHA256>.deriveKey(inputKeyMaterial: key, salt: sealed[4..<20],
                                                 info: Data("yomochi/1 file".utf8), outputByteCount: 32)
            var plain = Data(), rest = Data(sealed.dropFirst(20)), index: UInt32 = 0
            while !rest.isEmpty {
                let chunk = rest.prefix((1 << 20) + 16)
                rest = Data(rest.dropFirst(chunk.count))
                let nonce = Data(count: 7) + withUnsafeBytes(of: index.bigEndian) { Data($0) } + [rest.isEmpty ? 1 : 0]
                plain += try AES.GCM.open(.init(combined: nonce + chunk), using: fileKey)
                index += 1
            }
            let length = Int(plain[0]) << 8 | Int(plain[1])
            XCTAssertEqual(try JSONDecoder().decode([String: String].self, from: plain[2..<2 + length]), ["name": name])
            XCTAssertEqual(plain.dropFirst(2 + length), book, "\(size) bytes")
        }
    }
}
