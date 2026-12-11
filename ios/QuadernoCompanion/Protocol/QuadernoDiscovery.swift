import Foundation
import Network
import Darwin

/// Discovers Fujitsu Quaderno devices over local Wi-Fi or iOS Personal Hotspot (bridge100 / en0)
/// via parallel TCP 8443/8080 subnet probing, plus Wake-on-LAN UDP Magic Packet waking.
enum QuadernoDiscovery {
    static func scan(timeoutSeconds: Double = 3.5) async -> [DiscoveredQuaderno] {
        let prefixes = localIPv4Prefixes()
        var candidates: [String] = []
        for prefix in prefixes {
            for host in 1...254 {
                candidates.append("\(prefix).\(host)")
            }
        }
        // Always include standard iOS Personal Hotspot range (172.20.10.2..15)
        if !prefixes.contains("172.20.10") {
            for host in 2...15 {
                candidates.append("172.20.10.\(host)")
            }
        }
        let uniqueIps = Array(Set(candidates))
        var found: [DiscoveredQuaderno] = []

        await withTaskGroup(of: DiscoveredQuaderno?.self) { group in
            // Limit concurrency cleanly to avoid exhausting iOS file descriptors
            var iterator = uniqueIps.makeIterator()
            let maxConcurrent = 48
            for _ in 0..<maxConcurrent {
                if let ip = iterator.next() {
                    group.addTask { await probeQuadernoHost(ip: ip, timeoutMs: 450) }
                }
            }
            while let result = await group.next() {
                if let device = result {
                    found.append(device)
                }
                if let nextIp = iterator.next() {
                    group.addTask { await probeQuadernoHost(ip: nextIp, timeoutMs: 450) }
                }
            }
        }
        return found.sorted { $0.hostIp < $1.hostIp }
    }

    private static func probeQuadernoHost(ip: String, timeoutMs: Int) async -> DiscoveredQuaderno? {
        if await probeTcpPort(host: ip, port: 8443, timeoutMs: timeoutMs) {
            let service = ip.hasPrefix("172.20.10.") ? "iOS 熱點 · HTTPS" : "區網 Wi-Fi · HTTPS"
            return DiscoveredQuaderno(name: "Quaderno (\(ip))", hostIp: ip, serviceType: service)
        }
        return nil
    }

    /// Fast non-blocking TCP port reachability probe using Apple's Network.framework.
    static func probeTcpPort(host: String, port: UInt16, timeoutMs: Int = 1500) async -> Bool {
        await withCheckedContinuation { continuation in
            let queue = DispatchQueue(label: "quaderno.probe.\(host).\(port)")
            guard let nwPort = NWEndpoint.Port(rawValue: port) else {
                continuation.resume(returning: false)
                return
            }
            let conn = NWConnection(host: NWEndpoint.Host(host), port: nwPort, using: .tcp)
            let stateBox = ProbeOnceBox()

            conn.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    if stateBox.finish() {
                        conn.cancel()
                        continuation.resume(returning: true)
                    }
                case .failed, .cancelled:
                    if stateBox.finish() {
                        conn.cancel()
                        continuation.resume(returning: false)
                    }
                default:
                    break
                }
            }
            conn.start(queue: queue)
            queue.asyncAfter(deadline: .now() + .milliseconds(timeoutMs)) {
                if stateBox.finish() {
                    conn.cancel()
                    continuation.resume(returning: false)
                }
            }
        }
    }

    /// Sends Wake-on-LAN Magic Packets over UDP broadcast & directed subnet broadcast to wake sleeping Quaderno.
    static func sendWakeBurst(macAddress: String, ipAddress: String) {
        let hexPairs = macAddress
            .replacingOccurrences(of: "-", with: ":")
            .split(separator: ":")
            .compactMap { UInt8($0, radix: 16) }
        guard hexPairs.count == 6 else { return }

        var packet = [UInt8](repeating: 0xFF, count: 6)
        for _ in 0..<16 { packet.append(contentsOf: hexPairs) }

        var targets = ["255.255.255.255"]
        let parts = ipAddress.split(separator: ".")
        if parts.count == 4 {
            targets.append("\(parts[0]).\(parts[1]).\(parts[2]).255")
            targets.append(ipAddress)
        }

        let sock = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        guard sock >= 0 else { return }
        defer { close(sock) }
        var broadcast: Int32 = 1
        setsockopt(sock, SOL_SOCKET, SO_BROADCAST, &broadcast, socklen_t(MemoryLayout<Int32>.size))

        for target in targets {
            for port: UInt16 in [9, 7] {
                var addr = sockaddr_in()
                addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
                addr.sin_family = sa_family_t(AF_INET)
                addr.sin_port = port.bigEndian
                inet_pton(AF_INET, target, &addr.sin_addr)
                packet.withUnsafeBytes { ptr in
                    withUnsafePointer(to: &addr) { addrPtr in
                        addrPtr.withMemoryRebound(to: sockaddr.self, capacity: 1) { saPtr in
                            _ = sendto(sock, ptr.baseAddress, packet.count, 0, saPtr, socklen_t(MemoryLayout<sockaddr_in>.size))
                        }
                    }
                }
            }
        }
    }

    /// Enumerates local IPv4 /24 prefixes (Wi-Fi en0 and iOS Personal Hotspot bridge100).
    private static func localIPv4Prefixes() -> [String] {
        var result: [String] = []
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return result }
        defer { freeifaddrs(ifaddr) }

        var ptr: UnsafeMutablePointer<ifaddrs>? = first
        while let current = ptr {
            let iface = current.pointee
            let name = String(cString: iface.ifa_name)
            if (name.hasPrefix("en") || name.hasPrefix("bridge")),
               let sa = iface.ifa_addr, sa.pointee.sa_family == UInt8(AF_INET) {
                var hostname = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                if getnameinfo(sa, socklen_t(sa.pointee.sa_len), &hostname, socklen_t(hostname.count), nil, 0, NI_NUMERICHOST) == 0 {
                    let ip = String(cString: hostname)
                    let parts = ip.split(separator: ".")
                    if parts.count == 4 && !ip.hasPrefix("127.") && !ip.hasPrefix("169.254.") {
                        result.append("\(parts[0]).\(parts[1]).\(parts[2])")
                    }
                }
            }
            ptr = iface.ifa_next
        }
        return Array(Set(result))
    }
}

private final class ProbeOnceBox: @unchecked Sendable {
    private let lock = NSLock()
    private var done = false
    func finish() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if done { return false }
        done = true
        return true
    }
}
