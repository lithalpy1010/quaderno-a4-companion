import Foundation
import Combine
import CoreBluetooth
import UIKit
#if canImport(CoreNFC)
import CoreNFC
#endif

/// iOS CoreBluetooth BLE scanner helper for finding nearby Quaderno devices.
final class QuadernoBluetoothScanner: NSObject, ObservableObject, CBCentralManagerDelegate {
    @Published var devices: [BluetoothDeviceItem] = []
    @Published var statusText: String = ""
    @Published var isScanning: Bool = false

    private var central: CBCentralManager?
    private var seen: [UUID: BluetoothDeviceItem] = [:]

    func startScan() {
        seen.removeAll()
        devices = []
        statusText = "正在掃描附近藍牙裝置..."
        isScanning = true
        if central == nil {
            central = CBCentralManager(delegate: self, queue: .main)
        } else {
            beginScanningIfPoweredOn()
        }
    }

    func stopScan() {
        central?.stopScan()
        isScanning = false
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn:
            beginScanningIfPoweredOn()
        case .poweredOff:
            isScanning = false
            statusText = "請先於 iOS 設定中開啟藍牙"
        case .unauthorized:
            isScanning = false
            statusText = "尚未授予藍牙權限，請於系統設定開啟"
        case .unsupported:
            isScanning = false
            statusText = "此裝置不支援藍牙掃描"
        default:
            break
        }
    }

    private func beginScanningIfPoweredOn() {
        guard let central, central.state == .poweredOn else { return }
        central.scanForPeripherals(withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: false])
        DispatchQueue.main.asyncAfter(deadline: .now() + 5.0) { [weak self] in
            guard let self, self.isScanning else { return }
            self.stopScan()
            self.statusText = self.devices.isEmpty ? "未掃描到藍牙裝置，請確認 Quaderno 已開啟藍牙" : "找到 \(self.devices.count) 個藍牙裝置"
        }
    }

    func centralManager(
        _ central: CBCentralManager,
        didDiscover peripheral: CBPeripheral,
        advertisementData: [String: Any],
        rssi RSSI: NSNumber
    ) {
        let name = peripheral.name ?? (advertisementData[CBAdvertisementDataLocalNameKey] as? String) ?? ""
        guard !name.isEmpty else { return }
        let lower = name.lowercased()
        let likely = lower.contains("quaderno") || lower.contains("fmv") || lower.contains("dpt") || lower.contains("fujitsu")
        let item = BluetoothDeviceItem(id: peripheral.identifier, name: name, rssi: RSSI.intValue, isLikelyQuaderno: likely)
        seen[peripheral.identifier] = item
        devices = seen.values.sorted { lhs, rhs in
            if lhs.isLikelyQuaderno != rhs.isLikelyQuaderno { return lhs.isLikelyQuaderno }
            return lhs.rssi > rhs.rssi
        }
    }
}

/// Guarded iOS CoreNFC helper (available on iPhone with NFC hardware; gracefully reports unavailable on iPad).
final class QuadernoNfcReader: NSObject {
    private var onResult: ((String) -> Void)?
    #if canImport(CoreNFC)
    private var session: NFCNDEFReaderSession?
    #endif

    static var isAvailable: Bool {
        #if canImport(CoreNFC)
        return NFCNDEFReaderSession.readingAvailable
        #else
        return false
        #endif
    }

    func startScan(onResult: @escaping (String) -> Void) {
        self.onResult = onResult
        #if canImport(CoreNFC)
        guard NFCNDEFReaderSession.readingAvailable else {
            onResult("此裝置（如 iPad）不支援 NFC 硬體，請改用 Wi-Fi／熱點連線")
            return
        }
        let s = NFCNDEFReaderSession(delegate: self, queue: .main, invalidateAfterFirstRead: true)
        s.alertMessage = "請將 iPhone 頂端輕靠 Quaderno 機身 NFC 感應區"
        self.session = s
        s.begin()
        #else
        onResult("此裝置不支援 NFC")
        #endif
    }
}

#if canImport(CoreNFC)
extension QuadernoNfcReader: NFCNDEFReaderSessionDelegate {
    func readerSession(_ session: NFCNDEFReaderSession, didInvalidateWithError error: Error) {
        let nsErr = error as NSError
        if nsErr.code != NFCReaderError.readerSessionInvalidationErrorUserCanceled.rawValue &&
            nsErr.code != NFCReaderError.readerSessionInvalidationErrorFirstNDEFTagRead.rawValue {
            onResult?("NFC 結束：\(error.localizedDescription)")
        }
    }

    func readerSession(_ session: NFCNDEFReaderSession, didDetectNDEFs messages: [NFCNDEFMessage]) {
        let texts = messages.flatMap(\.records).compactMap { String(data: $0.payload, encoding: .utf8) }
        onResult?(texts.isEmpty ? "NFC 感應成功，將嘗試喚醒並連線 Quaderno" : "NFC 感應成功：\(texts.joined(separator: " "))")
    }
}
#endif
