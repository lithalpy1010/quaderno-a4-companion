import Foundation

/// Compact zero-dependency unsigned arbitrary-precision integer supporting 2048-bit
/// Diffie-Hellman modular exponentiation (RFC 3526 Group 14) for Fujitsu Quaderno pairing.
struct BigUInt: Comparable, Equatable {
    // Little-endian base-2^32 limbs, with no trailing zero limbs (zero is empty array).
    private var limbs: [UInt32]

    static let zero = BigUInt(limbs: [])
    static let one = BigUInt(limbs: [1])
    static let two = BigUInt(limbs: [2])

    private init(limbs: [UInt32]) {
        var trimmed = limbs
        while trimmed.last == 0 { trimmed.removeLast() }
        self.limbs = trimmed
    }

    init(_ value: UInt64) {
        if value == 0 {
            self.limbs = []
        } else if value <= UInt64(UInt32.max) {
            self.limbs = [UInt32(value)]
        } else {
            self.limbs = [UInt32(value & 0xFFFF_FFFF), UInt32(value >> 32)]
        }
    }

    init(bigEndianData data: Data) {
        let bytes = Array(data)
        var res: [UInt32] = []
        var idx = bytes.count
        while idx > 0 {
            let start = max(0, idx - 4)
            var word: UInt32 = 0
            for i in start..<idx {
                word = (word << 8) | UInt32(bytes[i])
            }
            res.append(word)
            idx = start
        }
        self.init(limbs: res)
    }

    init?(hex: String) {
        let clean = hex.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return nil }
        let padded = clean.count.isMultiple(of: 2) ? clean : "0" + clean
        var bytes: [UInt8] = []
        bytes.reserveCapacity(padded.count / 2)
        var idx = padded.startIndex
        while idx < padded.endIndex {
            let next = padded.index(idx, offsetBy: 2)
            guard let b = UInt8(padded[idx..<next], radix: 16) else { return nil }
            bytes.append(b)
            idx = next
        }
        self.init(bigEndianData: Data(bytes))
    }

    var isZero: Bool { limbs.isEmpty }

    var bitWidth: Int {
        guard let top = limbs.last else { return 0 }
        return (limbs.count - 1) * 32 + (32 - top.leadingZeroBitCount)
    }

    func bit(at index: Int) -> Bool {
        let limbIdx = index / 32
        guard limbIdx >= 0 && limbIdx < limbs.count else { return false }
        return ((limbs[limbIdx] >> (index % 32)) & 1) != 0
    }

    func toFixedBigEndianData(length: Int) -> Data {
        var out = [UInt8](repeating: 0, count: length)
        var pos = length - 1
        for limb in limbs {
            for shift in [0, 8, 16, 24] {
                if pos < 0 { break }
                out[pos] = UInt8((limb >> shift) & 0xFF)
                pos -= 1
            }
            if pos < 0 { break }
        }
        return Data(out)
    }

    static func < (lhs: BigUInt, rhs: BigUInt) -> Bool {
        if lhs.limbs.count != rhs.limbs.count {
            return lhs.limbs.count < rhs.limbs.count
        }
        for i in stride(from: lhs.limbs.count - 1, through: 0, by: -1) {
            if lhs.limbs[i] != rhs.limbs[i] {
                return lhs.limbs[i] < rhs.limbs[i]
            }
        }
        return false
    }

    static func - (lhs: BigUInt, rhs: BigUInt) -> BigUInt {
        precondition(lhs >= rhs, "BigUInt underflow")
        var out = lhs.limbs
        var borrow: Int64 = 0
        for i in 0..<out.count {
            let sub: Int64 = i < rhs.limbs.count ? Int64(rhs.limbs[i]) : 0
            var diff = Int64(out[i]) - sub - borrow
            if diff < 0 {
                diff += (1 << 32)
                borrow = 1
            } else {
                borrow = 0
            }
            out[i] = UInt32(diff)
        }
        return BigUInt(limbs: out)
    }

    static func * (lhs: BigUInt, rhs: BigUInt) -> BigUInt {
        if lhs.isZero || rhs.isZero { return .zero }
        var out = [UInt32](repeating: 0, count: lhs.limbs.count + rhs.limbs.count)
        for i in 0..<lhs.limbs.count {
            var carry: UInt64 = 0
            let a = UInt64(lhs.limbs[i])
            for j in 0..<rhs.limbs.count {
                let prod = a * UInt64(rhs.limbs[j]) + UInt64(out[i + j]) + carry
                out[i + j] = UInt32(prod & 0xFFFF_FFFF)
                carry = prod >> 32
            }
            out[i + rhs.limbs.count] = UInt32(carry)
        }
        return BigUInt(limbs: out)
    }

    func shiftedLeft(by bits: Int) -> BigUInt {
        guard !isZero && bits > 0 else { return self }
        let wordShift = bits / 32
        let bitShift = bits % 32
        var out = [UInt32](repeating: 0, count: limbs.count + wordShift + 1)
        if bitShift == 0 {
            for i in 0..<limbs.count { out[i + wordShift] = limbs[i] }
        } else {
            var carry: UInt32 = 0
            for i in 0..<limbs.count {
                let cur = limbs[i]
                out[i + wordShift] = (cur << bitShift) | carry
                carry = cur >> (32 - bitShift)
            }
            out[limbs.count + wordShift] = carry
        }
        return BigUInt(limbs: out)
    }

    static func % (lhs: BigUInt, rhs: BigUInt) -> BigUInt {
        precondition(!rhs.isZero, "Division by zero")
        if lhs < rhs { return lhs }
        var rem = lhs
        let rhsBits = rhs.bitWidth
        while rem >= rhs {
            var shift = rem.bitWidth - rhsBits
            var candidate = rhs.shiftedLeft(by: shift)
            if candidate > rem {
                shift -= 1
                candidate = rhs.shiftedLeft(by: shift)
            }
            rem = rem - candidate
        }
        return rem
    }

    /// Computes (self ^ exponent) mod modulus via binary square-and-multiply.
    func modPow(_ exponent: BigUInt, modulus: BigUInt) -> BigUInt {
        precondition(!modulus.isZero)
        if modulus == .one { return .zero }
        var result = BigUInt.one
        var base = self % modulus
        let bits = exponent.bitWidth
        for i in 0..<bits {
            if exponent.bit(at: i) {
                result = (result * base) % modulus
            }
            base = (base * base) % modulus
        }
        return result
    }
}
