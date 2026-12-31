import SwiftUI
import UIKit

enum KtvTheme {
    private static func adaptive(
        dark: UInt32,
        darkAlpha: CGFloat = 1.0,
        light: UInt32,
        lightAlpha: CGFloat = 1.0
    ) -> Color {
        Color(uiColor: UIColor { traits in
            if traits.userInterfaceStyle == .light {
                return UIColor(hex: light, alpha: lightAlpha)
            }
            return UIColor(hex: dark, alpha: darkAlpha)
        })
    }

    static let bgDeep = adaptive(dark: 0x090614, light: 0xF3F5FA)
    static let surface = adaptive(dark: 0x141026, light: 0xFFFFFF)
    static let surfaceElevated = adaptive(dark: 0x1E1838, light: 0xE9EEF6)
    static let borderSubtle = adaptive(dark: 0xFFFFFF, darkAlpha: 0.10, light: 0x0F172A, lightAlpha: 0.12)
    static let neonPink = adaptive(dark: 0xFF2E93, light: 0xE11D74)
    static let neonCyan = adaptive(dark: 0x00E5FF, light: 0x0284C7)
    static let onCyanText = adaptive(dark: 0x08101C, light: 0xFFFFFF)
    static let gold = adaptive(dark: 0xFFC93C, light: 0xD97706)
    static let violet = adaptive(dark: 0x8B5CF6, light: 0x7C3AED)
    static let green = adaptive(dark: 0x22C55E, light: 0x16A34A)
    static let textPrimary = adaptive(dark: 0xF8FAFC, light: 0x0F172A)
    static let textSecondary = adaptive(dark: 0x94A3B8, light: 0x475569)

    static let pinkVioletGradient = LinearGradient(
        colors: [Color(hex: 0xFF2E93), Color(hex: 0x8B5CF6)],
        startPoint: .leading,
        endPoint: .trailing
    )

    static let cyanBlueGradient = LinearGradient(
        colors: [Color(hex: 0x00E5FF), Color(hex: 0x3B82F6)],
        startPoint: .leading,
        endPoint: .trailing
    )
}

extension UIColor {
    convenience init(hex: UInt32, alpha: CGFloat = 1.0) {
        let r = CGFloat((hex >> 16) & 0xFF) / 255.0
        let g = CGFloat((hex >> 8) & 0xFF) / 255.0
        let b = CGFloat(hex & 0xFF) / 255.0
        self.init(red: r, green: g, blue: b, alpha: alpha)
    }
}

extension Color {
    init(hex: UInt32, alpha: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: alpha)
    }
}
