import SwiftUI

enum KtvTheme {
    static let bgDeep = Color(hex: 0x090614)
    static let surface = Color(hex: 0x141026)
    static let surfaceElevated = Color(hex: 0x1E1838)
    static let neonPink = Color(hex: 0xFF2E93)
    static let neonCyan = Color(hex: 0x00E5FF)
    static let gold = Color(hex: 0xFFC93C)
    static let violet = Color(hex: 0x8B5CF6)
    static let green = Color(hex: 0x22C55E)
    static let textPrimary = Color(hex: 0xF8FAFC)
    static let textSecondary = Color(hex: 0x94A3B8)

    static let pinkVioletGradient = LinearGradient(
        colors: [neonPink, violet],
        startPoint: .leading,
        endPoint: .trailing
    )

    static let cyanBlueGradient = LinearGradient(
        colors: [neonCyan, Color(hex: 0x3B82F6)],
        startPoint: .leading,
        endPoint: .trailing
    )
}

extension Color {
    init(hex: UInt32, alpha: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: alpha)
    }
}
