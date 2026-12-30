import Foundation
import Security

/// Remembers each Kobo's PIN and link code in the Keychain, shared between the
/// app and the Share extension (keychain-access-groups in both targets'
/// entitlements).
enum PINStore {
    static func pin(for koboID: String) -> String? { Secret.pin.value(for: koboID) }
    static func save(_ pin: String?, for koboID: String) { Secret.pin.save(pin, for: koboID) }

    static func link(for koboID: String) -> LinkCode? { Secret.link.value(for: koboID).flatMap { LinkCode($0) } }
    static func save(_ link: LinkCode?, for koboID: String) { Secret.link.save(link?.value, for: koboID) }
}

private enum Secret: String {
    case pin = "Yomochi PIN", link = "Yomochi link code"

    private func query(_ koboID: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: rawValue,
            kSecAttrAccount as String: koboID,
        ]
    }

    func value(for koboID: String) -> String? {
        var result: AnyObject?
        let query = query(koboID).merging([kSecReturnData as String: true]) { $1 }
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    func save(_ value: String?, for koboID: String) {
        SecItemDelete(query(koboID) as CFDictionary)
        guard let value else { return }
        let add = query(koboID).merging([
            kSecValueData as String: Data(value.utf8),
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlock,
        ]) { $1 }
        SecItemAdd(add as CFDictionary, nil)
    }
}
