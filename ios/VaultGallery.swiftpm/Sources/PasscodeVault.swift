import Foundation
import CommonCrypto
import Security

/// What is stored for the passcode: never the code itself, only a salted PBKDF2 hash.
struct PasscodeRecord: Codable, Sendable {
    var salt: Data
    var hash: Data
    var length: Int
    var rounds: Int
}

/// Stores the passcode hash in the Keychain (this device only). If the Keychain is unavailable,
/// which can happen with some sideloading tools, it falls back to a protected file in the app's sandbox.
enum PasscodeVault {
    private static let service = "com.mangashaduston.vaultgallery.passcode"
    private static let account = "passcode"
    private static let defaultRounds = 150_000

    private static var fallbackURL: URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("passcode.json")
    }

    static func load() -> PasscodeRecord? {
        guard let data = keychainRead() ?? (try? Data(contentsOf: fallbackURL)) else { return nil }
        return try? JSONDecoder().decode(PasscodeRecord.self, from: data)
    }

    static func save(code: String) throws {
        var salt = Data(count: 16)
        let status = salt.withUnsafeMutableBytes { SecRandomCopyBytes(kSecRandomDefault, 16, $0.baseAddress!) }
        guard status == errSecSuccess else { throw CocoaError(.fileWriteUnknown) }
        let record = PasscodeRecord(salt: salt, hash: derive(code, salt: salt, rounds: defaultRounds),
                                    length: code.count, rounds: defaultRounds)
        let data = try JSONEncoder().encode(record)
        if keychainWrite(data) {
            try? FileManager.default.removeItem(at: fallbackURL)
        } else {
            try data.write(to: fallbackURL, options: [.atomic, .completeFileProtection])
        }
    }

    static func verify(_ code: String, against record: PasscodeRecord) -> Bool {
        let candidate = derive(code, salt: record.salt, rounds: record.rounds)
        guard candidate.count == record.hash.count else { return false }
        // Constant-time comparison.
        var diff: UInt8 = 0
        for (a, b) in zip(candidate, record.hash) { diff |= a ^ b }
        return diff == 0
    }

    static func erase() {
        SecItemDelete(baseQuery as CFDictionary)
        try? FileManager.default.removeItem(at: fallbackURL)
    }

    private static func derive(_ code: String, salt: Data, rounds: Int) -> Data {
        var out = Data(count: 32)
        let password = Array(code.utf8).map { CChar(bitPattern: $0) }
        out.withUnsafeMutableBytes { outBuf in
            salt.withUnsafeBytes { saltBuf in
                _ = CCKeyDerivationPBKDF(
                    CCPBKDFAlgorithm(kCCPBKDF2),
                    password, password.count,
                    saltBuf.bindMemory(to: UInt8.self).baseAddress, salt.count,
                    CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                    UInt32(rounds),
                    outBuf.bindMemory(to: UInt8.self).baseAddress, 32
                )
            }
        }
        return out
    }

    private static var baseQuery: [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service,
         kSecAttrAccount as String: account]
    }

    private static func keychainRead() -> Data? {
        var query = baseQuery
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne
        var item: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &item) == errSecSuccess else { return nil }
        return item as? Data
    }

    private static func keychainWrite(_ data: Data) -> Bool {
        SecItemDelete(baseQuery as CFDictionary)
        var query = baseQuery
        query[kSecValueData as String] = data
        query[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
        return SecItemAdd(query as CFDictionary, nil) == errSecSuccess
    }
}
