import Foundation

extension UserDefaults {
    /// Shared by the app and the Share extension: known Kobos and sent books.
    static let yomochi = UserDefaults(suiteName: "group.dev.yomochi") ?? .standard
}
