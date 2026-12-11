import SwiftUI
import UIKit

/// Dots plus a number pad. Calls `onComplete` once `length` digits are entered;
/// if it returns false the dots shake and clear.
struct PasscodeEntryView: View {
    var title: String
    var message: String?
    var length: Int
    var disabled: Bool = false
    var onComplete: (String) async -> Bool
    var footer: AnyView? = nil

    @State private var entered = ""
    @State private var checking = false
    @State private var shakes: CGFloat = 0

    var body: some View {
        ZStack {
            VaultBackground()
            VStack(spacing: 20) {
                Spacer(minLength: 12)
                Image(systemName: "lock.fill")
                    .font(.system(size: 36))
                Text(title)
                    .font(.title2.weight(.semibold))
                    .multilineTextAlignment(.center)
                Text(message ?? " ")
                    .font(.subheadline)
                    .foregroundStyle(.white.opacity(0.8))
                    .multilineTextAlignment(.center)
                    .frame(minHeight: 40, alignment: .top)
                dots
                Spacer(minLength: 12)
                keypad
                    .opacity(disabled ? 0.35 : 1)
                    .disabled(disabled || checking)
                if let footer {
                    footer
                } else {
                    Text(" ").font(.callout)
                }
            }
            .foregroundStyle(.white)
            .padding(.horizontal, 24)
            .padding(.bottom, 16)
            .frame(maxWidth: 380)
        }
        .onChange(of: length) { _, _ in entered = "" }
    }

    private var dots: some View {
        HStack(spacing: 18) {
            ForEach(0..<length, id: \.self) { index in
                Circle()
                    .strokeBorder(.white, lineWidth: 1.5)
                    .background(Circle().fill(index < entered.count ? Color.white : Color.clear))
                    .frame(width: 14, height: 14)
            }
        }
        .modifier(ShakeEffect(animatableData: shakes))
        .accessibilityElement()
        .accessibilityLabel("\(entered.count) of \(length) digits entered")
    }

    private var keypad: some View {
        let rows: [[String]] = [["1", "2", "3"], ["4", "5", "6"], ["7", "8", "9"], ["", "0", "⌫"]]
        return VStack(spacing: 16) {
            ForEach(rows, id: \.self) { row in
                HStack(spacing: 24) {
                    ForEach(row, id: \.self) { key in
                        keyButton(key)
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func keyButton(_ key: String) -> some View {
        switch key {
        case "":
            Color.clear.frame(width: 76, height: 76)
        case "⌫":
            Button {
                if !entered.isEmpty { entered.removeLast() }
            } label: {
                Image(systemName: "delete.left")
                    .font(.title2)
                    .frame(width: 76, height: 76)
                    .contentShape(Circle())
            }
            .accessibilityLabel("Delete")
        default:
            Button { press(key) } label: {
                Text(key)
                    .font(.system(size: 32, weight: .regular, design: .rounded))
                    .frame(width: 76, height: 76)
                    .background(Circle().fill(.white.opacity(0.16)))
                    .contentShape(Circle())
            }
        }
    }

    private func press(_ digit: String) {
        guard entered.count < length, !checking else { return }
        entered.append(digit)
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
        guard entered.count == length else { return }
        let code = entered
        checking = true
        Task {
            let ok = await onComplete(code)
            if !ok {
                UINotificationFeedbackGenerator().notificationOccurred(.error)
                withAnimation(.default) { shakes += 1 }
                try? await Task.sleep(for: .milliseconds(250))
            }
            entered = ""
            checking = false
        }
    }
}

struct ShakeEffect: GeometryEffect {
    var animatableData: CGFloat
    func effectValue(size: CGSize) -> ProjectionTransform {
        ProjectionTransform(CGAffineTransform(translationX: 10 * sin(animatableData * .pi * 4), y: 0))
    }
}

/// Creating a passcode on first launch, or changing it from Settings.
struct PasscodeSetupView: View {
    enum Mode { case create, change }
    private enum Step { case current, new, confirm }

    var mode: Mode
    var onFinished: () -> Void = {}

    @Environment(LockManager.self) private var lock
    @State private var step: Step
    @State private var length = 6
    @State private var firstEntry = ""
    @State private var message: String?

    init(mode: Mode, onFinished: @escaping () -> Void = {}) {
        self.mode = mode
        self.onFinished = onFinished
        _step = State(initialValue: mode == .change ? .current : .new)
    }

    var body: some View {
        PasscodeEntryView(
            title: title,
            message: message ?? defaultMessage,
            length: step == .current ? lock.codeLength : length,
            onComplete: handle,
            footer: footer
        )
    }

    private var title: String {
        switch step {
        case .current: return "Enter Your Current Passcode"
        case .new: return mode == .create ? "Create a Passcode" : "Enter a New Passcode"
        case .confirm: return "Confirm Your Passcode"
        }
    }

    private var defaultMessage: String? {
        switch step {
        case .new: return mode == .create ? "This code is the only way to open your gallery." : nil
        case .confirm: return "Enter the same code again."
        case .current: return nil
        }
    }

    private var footer: AnyView? {
        switch step {
        case .new:
            return AnyView(
                Button(length == 6 ? "Use a 4-Digit Code" : "Use a 6-Digit Code") {
                    length = length == 6 ? 4 : 6
                }
                .font(.callout)
            )
        case .current where mode == .change, .confirm where mode == .change:
            return AnyView(Button("Cancel", action: onFinished).font(.callout))
        default:
            return nil
        }
    }

    private func handle(_ code: String) async -> Bool {
        switch step {
        case .current:
            if await lock.verify(code) {
                message = nil
                step = .new
                return true
            }
            message = "Incorrect passcode."
            return false
        case .new:
            firstEntry = code
            message = nil
            step = .confirm
            return true
        case .confirm:
            guard code == firstEntry else {
                message = "Passcodes didn't match. Try again."
                step = .new
                return false
            }
            do {
                try await lock.setPasscode(code)
                onFinished()
                return true
            } catch {
                message = "Couldn't save the passcode. Try again."
                step = .new
                return false
            }
        }
    }
}

struct LockScreenView: View {
    @Environment(LockManager.self) private var lock
    @Environment(GalleryStore.self) private var gallery
    @State private var message: String?
    @State private var showForgot = false
    @State private var confirmErase = false

    var body: some View {
        TimelineView(.periodic(from: .now, by: 1)) { context in
            let remaining = lock.lockoutRemaining(at: context.date)
            PasscodeEntryView(
                title: "Enter Passcode",
                message: remaining > 0 ? "Too many wrong attempts.\nTry again in \(format(remaining))." : message,
                length: lock.codeLength,
                disabled: remaining > 0,
                onComplete: { code in
                    let ok = await lock.unlock(with: code)
                    if !ok {
                        let n = lock.failedAttempts
                        message = n == 1 ? "Wrong passcode." : "Wrong passcode (\(n) attempts)."
                    }
                    return ok
                },
                footer: AnyView(
                    Button("Forgot Passcode?") { showForgot = true }
                        .font(.callout)
                )
            )
        }
        .alert("Forgot Your Passcode?", isPresented: $showForgot) {
            Button("Cancel", role: .cancel) {}
            Button("Erase Gallery…", role: .destructive) { confirmErase = true }
        } message: {
            Text("Your passcode can't be recovered or bypassed. The only way back in is to erase every photo and video in this app and start over.")
        }
        .alert("Erase Everything?", isPresented: $confirmErase) {
            Button("Cancel", role: .cancel) {}
            Button("Erase All Photos", role: .destructive) {
                gallery.eraseAll()
                lock.resetEverything()
            }
        } message: {
            Text("Every photo and video in the vault will be permanently deleted. This can't be undone.")
        }
    }

    private func format(_ seconds: TimeInterval) -> String {
        let s = Int(seconds.rounded(.up))
        return s >= 60 ? String(format: "%d:%02d", s / 60, s % 60) : "\(s) seconds"
    }
}
