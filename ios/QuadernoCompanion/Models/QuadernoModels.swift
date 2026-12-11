import Foundation
import UIKit

struct RemoteEntry: Identifiable, Codable, Hashable {
    let entryId: String
    let entryPath: String
    let entryName: String
    let entryType: String // "document" or "folder"
    let modifiedDate: String
    let fileSize: Int64

    var id: String { entryId.isEmpty ? entryPath : entryId }
    var isFolder: Bool { entryType == "folder" }

    var modifiedEpochMs: Int64 {
        let norm = modifiedDate.hasSuffix("Z") ? modifiedDate : "\(modifiedDate)Z"
        let fmt = ISO8601DateFormatter()
        fmt.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = fmt.date(from: norm) { return Int64(d.timeIntervalSince1970 * 1000) }
        fmt.formatOptions = [.withInternetDateTime]
        if let d = fmt.date(from: norm) { return Int64(d.timeIntervalSince1970 * 1000) }
        return 0
    }
}

struct DeviceStatus: Equatable {
    let batteryLevel: String
    let batteryStatus: String
    let storageFreeBytes: Int64
    let storageTotalBytes: Int64
    let firmwareVersion: String
    let owner: String
    let macAddress: String
    let btAddress: String

    var storageFreePercent: Int {
        guard storageTotalBytes > 0 else { return 0 }
        return min(100, max(0, Int((Double(storageFreeBytes) * 100.0) / Double(storageTotalBytes))))
    }

    var storageFreeGb: Double { Double(storageFreeBytes) / (1024.0 * 1024.0 * 1024.0) }
    var storageTotalGb: Double { Double(storageTotalBytes) / (1024.0 * 1024.0 * 1024.0) }
}

struct DiscoveredQuaderno: Identifiable, Hashable {
    var id: String { hostIp }
    let name: String
    let hostIp: String
    let serviceType: String
}

struct PairingSession {
    let addr: String
    let n1: Data
    let n2: Data
    let mac: Data
    let yb: Data
    let ya: Data
    let authKey: Data
    let keyWrapKey: Data
    let eHash: Data
    let m3hmac: Data
}

struct PairingCredentials {
    let clientId: String
    let privateKeyPem: String
    let caCertPem: String
}

struct NotebookSectionConfig: Identifiable, Codable, Equatable {
    var id: UUID = UUID()
    var name: String
    var template: String // cornell, grid, ruled, dot, meeting
    var pages: Int

    enum CodingKeys: String, CodingKey {
        case name, template, pages
    }

    init(id: UUID = UUID(), name: String, template: String, pages: Int) {
        self.id = id
        self.name = name
        self.template = template
        self.pages = pages
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.id = UUID()
        self.name = try c.decodeIfPresent(String.self, forKey: .name) ?? "主題"
        self.template = try c.decodeIfPresent(String.self, forKey: .template) ?? "ruled"
        self.pages = min(30, max(1, try c.decodeIfPresent(Int.self, forKey: .pages) ?? 8))
    }
}

struct CacheStats: Equatable {
    var tempFilesBytes: Int64 = 0
    var thumbsBytes: Int64 = 0
    var indexBytes: Int64 = 0

    var totalBytes: Int64 { tempFilesBytes + thumbsBytes + indexBytes }
}

enum PdfCompressionMode: String, CaseIterable {
    case grayscale = "grayscale"
    case color = "color"

    var label: String {
        switch self {
        case .grayscale: return "灰階壓縮"
        case .color: return "彩色壓縮"
        }
    }

    var shortLabel: String {
        switch self {
        case .grayscale: return "灰階"
        case .color: return "彩色"
        }
    }
}

struct ConvertedPdf {
    let title: String
    let suggestedFileName: String
    let pdfData: Data
}

struct BluetoothDeviceItem: Identifiable, Hashable {
    let id: UUID
    let name: String
    let rssi: Int
    let isLikelyQuaderno: Bool
}
