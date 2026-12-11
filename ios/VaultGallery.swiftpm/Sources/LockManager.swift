import Foundation
import Observation

@MainActor
@Observable
final class LockManager {
    enum Phase { case setup, locked, unlocked }

    private(set) var phase: Phase
    private(set) var codeLength: Int
    private(set) var failedAttempts: Int
    private(set) var lockedUntil: Date?

    /// Seconds the app may stay in the background before it locks. 0 locks immediately.
    var autoLockDelay: Int {
        didSet { defaults.set(autoLockDelay, forKey: Keys.autoLock) }
    }

    @ObservationIgnored private var backgroundedAt: Date?
    @ObservationIgnored private let defaults = UserDefaults.standard

    private enum Keys {
        static let launched = "hasLaunchedBefore"
        static let failed = "failedAttempts"
        static let lockedUntil = "lockedUntil"
        static let autoLock = "autoLockDelay"
    }

    /// Wrong attempts allowed before the keypad starts pausing.
    static let freeAttempts = 5

    init() {
        let defaults = UserDefaults.standard
        // Keychain items survive deleting the app, but the photos don't.
        // On a fresh install, drop any old passcode so the new install starts clean.
        if !defaults.bool(forKey: Keys.launched) {
            PasscodeVault.erase()
            defaults.set(true, forKey: Keys.launched)
        }
        let record = PasscodeVault.load()
        phase = record == nil ? .setup : .locked
        codeLength = record?.length ?? 6
        failedAttempts = defaults.integer(forKey: Keys.failed)
        lockedUntil = defaults.object(forKey: Keys.lockedUntil) as? Date
        autoLockDelay = defaults.integer(forKey: Keys.autoLock)
    }

    func lockoutRemaining(at date: Date = .now) -> TimeInterval {
        guard let lockedUntil else { return 0 }
        return max(0, lockedUntil.timeIntervalSince(date))
    }

    /// Checks the code and unlocks on success. Repeated failures pause the keypad for longer each time.
    func unlock(with code: String) async -> Bool {
        guard lockoutRemaining() == 0 else { return false }
        guard let record = PasscodeVault.load() else {
            phase = .setup
            return false
        }
        let ok = await Task.detached(priority: .userInitiated) {
            PasscodeVault.verify(code, against: record)
        }.value
        if ok {
            failedAttempts = 0
            lockedUntil = nil
            phase = .unlocked
        } else {
            failedAttempts += 1
            if failedAttempts >= Self.freeAttempts {
                let step = Double(failedAttempts - Self.freeAttempts)
                lockedUntil = Date().addingTimeInterval(min(30 * pow(2, step), 3600))
            }
        }
        defaults.set(failedAttempts, forKey: Keys.failed)
        defaults.set(lockedUntil, forKey: Keys.lockedUntil)
        return ok
    }

    /// Checks the code without changing the lock state (used when changing the passcode).
    func verify(_ code: String) async -> Bool {
        guard let record = PasscodeVault.load() else { return false }
        return await Task.detached(priority: .userInitiated) {
            PasscodeVault.verify(code, against: record)
        }.value
    }

    func setPasscode(_ code: String) async throws {
        try await Task.detached(priority: .userInitiated) {
            try PasscodeVault.save(code: code)
        }.value
        codeLength = code.count
        failedAttempts = 0
        lockedUntil = nil
        defaults.set(0, forKey: Keys.failed)
        defaults.removeObject(forKey: Keys.lockedUntil)
        phase = .unlocked
    }

    func lock() {
        if phase == .unlocked { phase = .locked }
    }

    func didEnterBackground() {
        backgroundedAt = Date()
        if autoLockDelay == 0 { lock() }
    }

    func didBecomeActive() {
        if let backgroundedAt, Date().timeIntervalSince(backgroundedAt) >= Double(autoLockDelay) {
            lock()
        }
        backgroundedAt = nil
    }

    /// Forgets the passcode. The caller also erases the gallery.
    func resetEverything() {
        PasscodeVault.erase()
        failedAttempts = 0
        lockedUntil = nil
        defaults.set(0, forKey: Keys.failed)
        defaults.removeObject(forKey: Keys.lockedUntil)
        codeLength = 6
        phase = .setup
    }
}
