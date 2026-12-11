import Foundation
import CommonCrypto
import Security

enum QuadernoCryptoError: LocalizedError {
    case invalidDhKey
    case randomFailure
    case aesFailure(Int32)
    case unwrapTooShort
    case unwrapHmacMismatch
    case rsaKeyGenerationFailed(String)
    case rsaSignFailed(String)

    var errorDescription: String? {
        switch self {
        case .invalidDhKey: return "裝置回傳的 Diffie-Hellman 公鑰無效"
        case .randomFailure: return "系統亂數產生失敗"
        case .aesFailure(let code): return "AES 加解密失敗 (錯誤碼 \(code))"
        case .unwrapTooShort: return "解密資料長度不足"
        case .unwrapHmacMismatch: return "解密 HMAC 驗證失敗"
        case .rsaKeyGenerationFailed(let m): return "RSA-2048 金鑰產生失敗：\(m)"
        case .rsaSignFailed(let m): return "RSA 簽章失敗：\(m)"
        }
    }
}

/// Byte-for-byte Swift implementation of the Fujitsu Quaderno Gen 2 / Sony Digital Paper
/// cryptographic pairing & authentication protocol (using Apple CommonCrypto + Security.framework).
enum QuadernoCrypto {
    // RFC 3526 Group 14 (2048-bit MODP Diffie-Hellman prime)
    static let dhPrime: BigUInt = BigUInt(hex:
        "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD1" +
        "29024E088A67CC74020BBEA63B139B22514A08798E3404DD" +
        "EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245" +
        "E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED" +
        "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3D" +
        "C2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F" +
        "83655D23DCA3AD961C62F356208552BB9ED529077096966D" +
        "670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B" +
        "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9" +
        "DE2BCBF6955817183995497CEA956AE515D2261898FA0510" +
        "15728E5A8AACAA68FFFFFFFFFFFFFFFF"
    )!

    static let dhGenerator = BigUInt.two

    static func randomBytes(_ count: Int) throws -> Data {
        var bytes = [UInt8](repeating: 0, count: count)
        let status = SecRandomCopyBytes(kSecRandomDefault, count, &bytes)
        guard status == errSecSuccess else { throw QuadernoCryptoError.randomFailure }
        return Data(bytes)
    }

    static func generateDhPrivateKey() throws -> BigUInt {
        BigUInt(bigEndianData: try randomBytes(32))
    }

    static func dhPublicKey(_ privateKey: BigUInt) -> BigUInt {
        dhGenerator.modPow(privateKey, modulus: dhPrime)
    }

    static func dhSharedSecret(otherPublicKey: BigUInt, privateKey: BigUInt) throws -> BigUInt {
        let maxAllowed = dhPrime - BigUInt.two
        guard otherPublicKey >= BigUInt.two && otherPublicKey <= maxAllowed else {
            throw QuadernoCryptoError.invalidDhKey
        }
        return otherPublicKey.modPow(privateKey, modulus: dhPrime)
    }

    static func hmacSha256(key: Data, chunks: [Data]) -> Data {
        var ctx = CCHmacContext()
        key.withUnsafeBytes { keyPtr in
            CCHmacInit(&ctx, CCHmacAlgorithm(kCCHmacAlgSHA256), keyPtr.baseAddress, key.count)
        }
        for chunk in chunks {
            chunk.withUnsafeBytes { ptr in
                if let base = ptr.baseAddress, chunk.count > 0 {
                    CCHmacUpdate(&ctx, base, chunk.count)
                }
            }
        }
        var mac = [UInt8](repeating: 0, count: Int(CC_SHA256_DIGEST_LENGTH))
        CCHmacFinal(&ctx, &mac)
        return Data(mac)
    }

    /// RFC 2898 PBKDF2-HMAC-SHA256 accepting raw binary passphrase bytes (matches Android & dpt-rp1-py).
    static func pbkdf2HmacSha256(password: Data, salt: Data, iterations: Int, dkLen: Int) -> Data {
        let hLen = Int(CC_SHA256_DIGEST_LENGTH)
        let blocks = (dkLen + hLen - 1) / hLen
        var out = Data()
        out.reserveCapacity(blocks * hLen)

        for blockIndex in 1...blocks {
            var be = UInt32(blockIndex).bigEndian
            let intBlock = Data(bytes: &be, count: 4)
            var u = hmacSha256(key: password, chunks: [salt, intBlock])
            var t = Array(u)
            if iterations > 1 {
                for _ in 1..<iterations {
                    u = hmacSha256(key: password, chunks: [u])
                    let uBytes = Array(u)
                    for j in 0..<t.count {
                        t[j] ^= uBytes[j]
                    }
                }
            }
            out.append(contentsOf: t)
        }
        return out.prefix(dkLen)
    }

    /// Sony/Quaderno key-wrap: AES-128-CBC(PKCS7(data || HMAC(authKey, data)[0..<8]), keyWrapKey, iv) || iv
    static func wrap(data: Data, authKey: Data, keyWrapKey: Data) throws -> Data {
        let kwa = hmacSha256(key: authKey, chunks: [data]).prefix(8)
        let iv = try randomBytes(16)
        var plain = Data()
        plain.append(data)
        plain.append(kwa)
        let encrypted = try aesCbc(operation: CCOperation(kCCEncrypt), input: plain, key: keyWrapKey, iv: iv)
        var result = Data()
        result.append(encrypted)
        result.append(iv)
        return result
    }

    /// Sony/Quaderno key-unwrap verifying trailing 8-byte HMAC tag.
    static func unwrap(wrapped: Data, authKey: Data, keyWrapKey: Data) throws -> Data {
        guard wrapped.count > 16 else { throw QuadernoCryptoError.unwrapTooShort }
        let iv = wrapped.suffix(16)
        let ciphertext = wrapped.prefix(wrapped.count - 16)
        let plain = try aesCbc(operation: CCOperation(kCCDecrypt), input: Data(ciphertext), key: keyWrapKey, iv: Data(iv))
        guard plain.count >= 8 else { throw QuadernoCryptoError.unwrapTooShort }
        let data = Data(plain.prefix(plain.count - 8))
        let kwa = Data(plain.suffix(8))
        let expected = hmacSha256(key: authKey, chunks: [data]).prefix(8)
        guard kwa == Data(expected) else { throw QuadernoCryptoError.unwrapHmacMismatch }
        return data
    }

    private static func aesCbc(operation: CCOperation, input: Data, key: Data, iv: Data) throws -> Data {
        let outCap = input.count + kCCBlockSizeAES128
        var outBuf = [UInt8](repeating: 0, count: outCap)
        var outLen: Int = 0
        let status = input.withUnsafeBytes { inPtr in
            key.withUnsafeBytes { keyPtr in
                iv.withUnsafeBytes { ivPtr in
                    CCCrypt(
                        operation,
                        CCAlgorithm(kCCAlgorithmAES),
                        CCOptions(kCCOptionPKCS7Padding),
                        keyPtr.baseAddress, key.count,
                        ivPtr.baseAddress,
                        inPtr.baseAddress, input.count,
                        &outBuf, outCap,
                        &outLen
                    )
                }
            }
        }
        guard status == CCCryptorStatus(kCCSuccess) else { throw QuadernoCryptoError.aesFailure(status) }
        return Data(bytes: outBuf, count: outLen)
    }

    // MARK: - RSA-2048 Key Pair, PEM Encoding & SHA256withRSA Signing

    static func generateRsa2048KeyPairPem() throws -> (publicPem: String, privatePem: String) {
        let attrs: [String: Any] = [
            kSecAttrKeyType as String: kSecAttrKeyTypeRSA,
            kSecAttrKeySizeInBits as String: 2048
        ]
        var error: Unmanaged<CFError>?
        guard let privKey = SecKeyCreateRandomKey(attrs as CFDictionary, &error) else {
            throw QuadernoCryptoError.rsaKeyGenerationFailed(error?.takeRetainedValue().localizedDescription ?? "unknown")
        }
        guard let pubKey = SecKeyCopyPublicKey(privKey) else {
            throw QuadernoCryptoError.rsaKeyGenerationFailed("無法取得公鑰")
        }
        guard let privDer = SecKeyCopyExternalRepresentation(privKey, &error) as Data?,
              let pubPkcs1Der = SecKeyCopyExternalRepresentation(pubKey, &error) as Data? else {
            throw QuadernoCryptoError.rsaKeyGenerationFailed(error?.takeRetainedValue().localizedDescription ?? "export failed")
        }
        // Quaderno /register expects X.509 SubjectPublicKeyInfo PEM ("-----BEGIN PUBLIC KEY-----")
        let spkiDer = wrapPkcs1PublicKeyToSpki(pubPkcs1Der)
        let pubPem = formatPem(type: "PUBLIC KEY", der: spkiDer)
        let privPem = formatPem(type: "RSA PRIVATE KEY", der: privDer)
        return (pubPem, privPem)
    }

    static func signNonceSha256Rsa(nonce: String, privateKeyPem: String) throws -> String {
        let cleanB64 = privateKeyPem
            .replacingOccurrences(of: "-----BEGIN RSA PRIVATE KEY-----", with: "")
            .replacingOccurrences(of: "-----END RSA PRIVATE KEY-----", with: "")
            .replacingOccurrences(of: "-----BEGIN PRIVATE KEY-----", with: "")
            .replacingOccurrences(of: "-----END PRIVATE KEY-----", with: "")
            .components(separatedBy: .whitespacesAndNewlines)
            .joined()
        guard let der = Data(base64Encoded: cleanB64) else {
            throw QuadernoCryptoError.rsaSignFailed("私鑰格式無效")
        }
        // Support both PKCS#1 (native iOS export) and PKCS#8 (if imported from Android/Python)
        let keyData = privateKeyPem.contains("BEGIN PRIVATE KEY") ? unwrapPkcs8ToPkcs1(der) ?? der : der
        let attrs: [String: Any] = [
            kSecAttrKeyType as String: kSecAttrKeyTypeRSA,
            kSecAttrKeyClass as String: kSecAttrKeyClassPrivate,
            kSecAttrKeySizeInBits as String: 2048
        ]
        var cfErr: Unmanaged<CFError>?
        guard let secKey = SecKeyCreateWithData(keyData as CFData, attrs as CFDictionary, &cfErr) else {
            throw QuadernoCryptoError.rsaSignFailed(cfErr?.takeRetainedValue().localizedDescription ?? "SecKeyCreateWithData failed")
        }
        let msg = Data(nonce.utf8)
        guard let sig = SecKeyCreateSignature(secKey, .rsaSignatureMessagePKCS1v15SHA256, msg as CFData, &cfErr) as Data? else {
            throw QuadernoCryptoError.rsaSignFailed(cfErr?.takeRetainedValue().localizedDescription ?? "SecKeyCreateSignature failed")
        }
        return sig.base64EncodedString()
    }

    private static func formatPem(type: String, der: Data) -> String {
        let b64 = der.base64EncodedString()
        var lines: [String] = []
        var idx = b64.startIndex
        while idx < b64.endIndex {
            let end = b64.index(idx, offsetBy: 64, limitedBy: b64.endIndex) ?? b64.endIndex
            lines.append(String(b64[idx..<end]))
            idx = end
        }
        return "-----BEGIN \(type)-----\n\(lines.joined(separator: "\n"))\n-----END \(type)-----"
    }

    /// Wraps PKCS#1 RSAPublicKey DER inside ASN.1 X.509 SubjectPublicKeyInfo.
    private static func wrapPkcs1PublicKeyToSpki(_ pkcs1: Data) -> Data {
        // AlgorithmIdentifier: SEQUENCE { OID rsaEncryption (1.2.840.113549.1.1.1), NULL }
        let algId = Data([0x30, 0x0D, 0x06, 0x09, 0x2A, 0x86, 0x48, 0x86, 0xF7, 0x0D, 0x01, 0x01, 0x01, 0x05, 0x00])
        var bitStringPayload = Data([0x00])
        bitStringPayload.append(pkcs1)
        let bitString = derWrap(tag: 0x03, content: bitStringPayload)
        var seqContent = Data()
        seqContent.append(algId)
        seqContent.append(bitString)
        return derWrap(tag: 0x30, content: seqContent)
    }

    /// Minimal ASN.1 parser to extract PKCS#1 OCTET STRING from a PKCS#8 PrivateKeyInfo if needed.
    private static func unwrapPkcs8ToPkcs1(_ pkcs8: Data) -> Data? {
        let bytes = Array(pkcs8)
        var idx = 0
        guard readDerHeader(bytes, &idx) == 0x30 else { return nil }
        guard readDerHeader(bytes, &idx) == 0x02 else { return nil } // version
        idx += 1 // skip version value 0x00
        guard let algLen = readDerElementLength(bytes, &idx, expectedTag: 0x30) else { return nil }
        idx += algLen // skip AlgorithmIdentifier
        guard let octLen = readDerElementLength(bytes, &idx, expectedTag: 0x04),
              idx + octLen <= bytes.count else { return nil }
        return Data(bytes[idx..<(idx + octLen)])
    }

    private static func readDerHeader(_ bytes: [UInt8], _ idx: inout Int) -> UInt8? {
        guard idx < bytes.count else { return nil }
        let tag = bytes[idx]; idx += 1
        guard readDerLength(bytes, &idx) != nil else { return nil }
        return tag
    }

    private static func readDerElementLength(_ bytes: [UInt8], _ idx: inout Int, expectedTag: UInt8) -> Int? {
        guard idx < bytes.count && bytes[idx] == expectedTag else { return nil }
        idx += 1
        return readDerLength(bytes, &idx)
    }

    private static func readDerLength(_ bytes: [UInt8], _ idx: inout Int) -> Int? {
        guard idx < bytes.count else { return nil }
        let first = Int(bytes[idx]); idx += 1
        if first < 0x80 { return first }
        let numBytes = first & 0x7F
        guard numBytes > 0 && numBytes <= 4 && idx + numBytes <= bytes.count else { return nil }
        var len = 0
        for _ in 0..<numBytes {
            len = (len << 8) | Int(bytes[idx])
            idx += 1
        }
        return len
    }

    private static func derWrap(tag: UInt8, content: Data) -> Data {
        var out = Data([tag])
        let len = content.count
        if len < 0x80 {
            out.append(UInt8(len))
        } else if len <= 0xFF {
            out.append(contentsOf: [0x81, UInt8(len)])
        } else {
            out.append(contentsOf: [0x82, UInt8((len >> 8) & 0xFF), UInt8(len & 0xFF)])
        }
        out.append(content)
        return out
    }
}
