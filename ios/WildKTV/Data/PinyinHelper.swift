import Foundation

enum PinyinHelper {
    private static let zhLocale = Locale(identifier: "zh_CN")

    /// Converts Chinese text into uppercase pinyin initials (e.g. "晴天 周杰伦" -> "QTZJL")
    /// using CoreFoundation's built-in Mandarin Latin transliteration.
    static func toInitials(_ text: String) -> String {
        guard !text.isEmpty else { return "" }
        let mutable = NSMutableString(string: text) as CFMutableString
        CFStringTransform(mutable, nil, kCFStringTransformToLatin, false)
        CFStringTransform(mutable, nil, kCFStringTransformStripDiacritics, false)
        let latin = (mutable as String).uppercased()

        var initials = ""
        var expectInitial = true
        for scalar in latin.unicodeScalars {
            if CharacterSet.alphanumerics.contains(scalar) {
                if expectInitial {
                    initials.append(Character(scalar))
                    expectInitial = false
                }
            } else {
                expectInitial = true
            }
        }
        return initials
    }

    /// Chinese pinyin alphabetical comparison matching Android Collator.getInstance(Locale.CHINA).
    static func compareChinese(_ lhs: String, _ rhs: String) -> Bool {
        lhs.compare(rhs, options: [.caseInsensitive, .diacriticInsensitive], range: nil, locale: zhLocale) == .orderedAscending
    }
}
