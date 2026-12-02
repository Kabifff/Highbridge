// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
import Foundation
import CoreBluetooth

// Same newline-delimited JSON protocol as the Windows helper. All Bluetooth state
// belongs to the main queue; the stdin reader dispatches commands onto that queue.
typealias JSON = [String: Any]
func emit(_ event: JSON) {
    guard let data = try? JSONSerialization.data(withJSONObject: event) else { return }
    FileHandle.standardOutput.write(data)
    FileHandle.standardOutput.write(Data([10]))
}
func uuidString(_ uuid: CBUUID) -> String {
    let s = uuid.uuidString.lowercased()
    if s.count == 4 { return "0000" + s + "-0000-1000-8000-00805f9b34fb" }
    if s.count == 8 { return s + "-0000-1000-8000-00805f9b34fb" }
    return s
}
func key(_ service: CBUUID, _ characteristic: CBUUID) -> String {
    uuidString(service) + "/" + uuidString(characteristic)
}
func characteristicKey(_ c: CBCharacteristic) -> String {
    guard let s = c.service else { return "" }
    return key(s.uuid, c.uuid)
}

// Stable machine-readable adapter errors; do not include peripheral identifiers or PINs.
func adapterProblem(_ state: CBManagerState) -> (message: String, code: String) {
    switch state {
    case .unauthorized: return ("Bluetooth permission denied. Enable Highbridge in System Settings > Privacy & Security > Bluetooth.", "permission")
    case .poweredOff: return ("Turn on Bluetooth in macOS System Settings.", "powered_off")
    case .unsupported: return ("This Mac does not support Bluetooth LE.", "unsupported")
    case .resetting: return ("Bluetooth is resetting. Reconnect when the adapter is ready.", "resetting")
    default: return ("Bluetooth adapter is not ready.", "not_ready")
    }
}

final class Helper: NSObject, CBCentralManagerDelegate, CBPeripheralDelegate {
    private var central: CBCentralManager!
    private var peripheral: CBPeripheral?
    private var discovered: [UUID: CBPeripheral] = [:]
    private var characteristics: [String: CBCharacteristic] = [:]
    private var discoveryRemaining = Set<String>()
    private var pending: JSON?
    private var waitingForAdapter = false
    private var connectingID: UUID?
    private var scanGeneration = 0
    private var scanning = false
    private var serial = 0
    private var waitingWrite: (CBCharacteristic, Data)?
    private var expectedKey: String?
    private var command: String { pending?["cmd"] as? String ?? "" }
    private var req: Int { pending?["req"] as? Int ?? 0 }

    func handle(_ c: JSON) {
        let name = c["cmd"] as? String ?? ""
        let request = c["req"] as? Int ?? 0
        if name == "quit" { shutdown() }
        if name == "stopScan" && pending == nil {
            stopScan()
            emit(["ev": "ok", "req": request])
            return
        }
        guard ["scan", "connect", "subscribe", "write", "read", "disconnect"].contains(name) else {
            emit(["ev": "error", "req": request, "message": "Unknown command"])
            return
        }
        guard pending == nil else {
            emit(["ev": "error", "req": request, "message": "Bluetooth is busy; retry the operation."])
            return
        }
        pending = c
        serial += 1
        let token = serial
        let seconds: Double = name == "connect" ? 53 : 17
        DispatchQueue.main.asyncAfter(deadline: .now() + seconds) { [weak self] in
            guard let self = self, self.serial == token, self.pending != nil else { return }
            self.fail("Bluetooth operation timed out. Check the radio and macOS pairing prompt.", code: "timeout")
            // Late CoreBluetooth callbacks cannot be matched safely after timeout.
            self.shutdown()
        }
        if name == "disconnect" {
            stopScan()
            if let p = peripheral { central?.cancelPeripheralConnection(p) }
            clearConnection()
            finish()
            return
        }
        if central == nil {
            waitingForAdapter = true
            central = CBCentralManager(delegate: self, queue: .main, options: [CBCentralManagerOptionShowPowerAlertKey: true])
        } else if central.state == .unknown || central.state == .resetting {
            waitingForAdapter = true
        } else { execute() }
    }

    private func shutdown() -> Never {
        stopScan()
        if let p = peripheral { central?.cancelPeripheralConnection(p) }
        exit(0)
    }

    private func finish(_ event: JSON = ["ev": "ok"]) {
        guard pending != nil else { return }
        var result = event
        result["req"] = req
        pending = nil
        expectedKey = nil
        waitingWrite = nil
        waitingForAdapter = false
        emit(result)
    }

    private func fail(_ message: String, code: String = "") {
        finish(["ev": "error", "message": message, "code": code])
    }

    private func fail(_ error: Error) {
        let e = error as NSError
        let auth = e.domain == CBATTErrorDomain && [5, 8, 15].contains(e.code)
        fail(auth ? "Pairing is required. Approve the macOS Bluetooth prompt and enter the radio PIN if asked." : e.localizedDescription,
             code: auth ? "auth" : "")
    }

    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        if central.state == .poweredOn {
            if waitingForAdapter { waitingForAdapter = false; execute() }
            return
        }
        // Unknown/resetting is normal during initial adapter startup. During a
        // connection or scan it invalidates outstanding CoreBluetooth callbacks.
        let active = peripheral != nil || scanning || connectingID != nil
        if !active && (central.state == .unknown || central.state == .resetting) { return }
        let problem = adapterProblem(central.state)
        emit(["ev": "noadapter", "message": problem.message, "code": problem.code])
        stopScan()
        if pending != nil { fail(problem.message, code: problem.code) }
        if active {
            // End this session rather than match late callbacks to new requests.
            emit(["ev": "disconnected"])
            shutdown()
        }
    }

    private func stopScan() {
        scanGeneration += 1
        if scanning {
            central?.stopScan()
            scanning = false
            emit(["ev": "scanDone"])
        }
    }

    private func execute() {
        guard let c = pending else { return }
        guard central.state == .poweredOn else {
            let problem = adapterProblem(central.state)
            fail(problem.message, code: problem.code)
            return
        }
        switch command {
        case "scan":
            stopScan()
            discovered.removeAll()
            scanning = true
            let generation = scanGeneration
            central.scanForPeripherals(withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: false])
            let seconds = max(2, min(60, c["seconds"] as? Int ?? 10))
            DispatchQueue.main.asyncAfter(deadline: .now() + Double(seconds)) { [weak self] in
                guard let self = self, self.scanGeneration == generation else { return }
                self.stopScan()
            }
            finish()
        case "connect":
            guard peripheral == nil else { fail("Disconnect the current radio first."); return }
            guard let id = c["id"] as? String, let uuid = UUID(uuidString: id) else {
                fail("Invalid macOS Bluetooth identifier. Scan for the radio again."); return
            }
            stopScan()
            connectingID = uuid
            if let p = discovered[uuid] ?? central.retrievePeripherals(withIdentifiers: [uuid]).first {
                beginConnection(p)
            } else {
                scanning = true
                central.scanForPeripherals(withServices: nil)
            }
        default:
            guard let p = peripheral, p.state == .connected else { fail("Not connected"); return }
            guard let s = c["service"] as? String, let ch = c["char"] as? String else {
                fail("Missing service or characteristic"); return
            }
            let k = s.lowercased() + "/" + ch.lowercased()
            guard let characteristic = characteristics[k] else {
                fail("Radio characteristic not found: " + ch, code: "missing"); return
            }
            expectedKey = k
            switch command {
            case "subscribe":
                guard characteristic.properties.contains(.notify) || characteristic.properties.contains(.indicate) else {
                    fail("Characteristic does not support notifications"); return
                }
                if characteristic.isNotifying { finish() }
                else { p.setNotifyValue(true, for: characteristic) }
            case "read":
                guard characteristic.properties.contains(.read) else { fail("Characteristic cannot be read"); return }
                // CoreBluetooth does not distinguish notification callbacks from read callbacks.
                // The Highbridge protocols read separate, non-notifying characteristics.
                guard !characteristic.isNotifying else { fail("Cannot read a subscribed characteristic"); return }
                p.readValue(for: characteristic)
            case "write":
                guard let encoded = c["data"] as? String, let data = Data(base64Encoded: encoded) else {
                    fail("Invalid base64 data"); return
                }
                if characteristic.properties.contains(.write) {
                    guard data.count <= p.maximumWriteValueLength(for: .withResponse) else {
                        fail("Write exceeds the radio's maximum value length"); return
                    }
                    p.writeValue(data, for: characteristic, type: .withResponse)
                } else if characteristic.properties.contains(.writeWithoutResponse) {
                    guard data.count <= p.maximumWriteValueLength(for: .withoutResponse) else {
                        fail("Write exceeds the radio's maximum value length"); return
                    }
                    if p.canSendWriteWithoutResponse {
                        p.writeValue(data, for: characteristic, type: .withoutResponse)
                        finish()
                    } else { waitingWrite = (characteristic, data) }
                } else { fail("Characteristic cannot be written") }
            default: fail("Unknown operation")
            }
        }
    }

    func centralManager(_ central: CBCentralManager, didDiscover p: CBPeripheral,
                        advertisementData ad: [String: Any], rssi RSSI: NSNumber) {
        discovered[p.identifier] = p
        if command == "connect", connectingID == p.identifier {
            stopScan()
            beginConnection(p)
            return
        }
        guard scanning else { return }
        let services = (ad[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? []).map(uuidString)
        let name = ad[CBAdvertisementDataLocalNameKey] as? String ?? p.name ?? ""
        emit(["ev": "device", "id": p.identifier.uuidString, "name": name,
              "rssi": RSSI.intValue, "services": services, "paired": false])
    }

    private func beginConnection(_ p: CBPeripheral) {
        peripheral = p
        p.delegate = self
        central.connect(p, options: nil)
    }

    func centralManager(_ central: CBCentralManager, didConnect p: CBPeripheral) {
        guard peripheral === p, command == "connect" else { central.cancelPeripheralConnection(p); return }
        p.discoverServices(nil)
    }

    func centralManager(_ central: CBCentralManager, didFailToConnect p: CBPeripheral, error: Error?) {
        guard peripheral === p else { return }
        if let error = error { fail(error) } else { fail("Couldn't connect to the radio.") }
        clearConnection()
    }

    func centralManager(_ central: CBCentralManager, didDisconnectPeripheral p: CBPeripheral, error: Error?) {
        guard peripheral === p else { return }
        if pending != nil { fail(error?.localizedDescription ?? "Radio disconnected") }
        clearConnection()
        emit(["ev": "disconnected"])
    }

    private func clearConnection() {
        peripheral = nil
        connectingID = nil
        characteristics.removeAll()
        discoveryRemaining.removeAll()
    }

    func peripheral(_ p: CBPeripheral, didDiscoverServices error: Error?) {
        guard peripheral === p, command == "connect" else { return }
        if let error = error { fail(error); central.cancelPeripheralConnection(p); return }
        let services = p.services ?? []
        discoveryRemaining = Set(services.map { uuidString($0.uuid) })
        if services.isEmpty { fail("Radio has no Bluetooth services."); central.cancelPeripheralConnection(p); return }
        for service in services { p.discoverCharacteristics(nil, for: service) }
    }

    func peripheral(_ p: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        guard peripheral === p, command == "connect" else { return }
        // A device can expose unrelated protected services. Keep available services;
        // requesting a missing radio characteristic later will give a specific error.
        if error == nil {
            for c in service.characteristics ?? [] { characteristics[key(service.uuid, c.uuid)] = c }
        }
        discoveryRemaining.remove(uuidString(service.uuid))
        if discoveryRemaining.isEmpty {
            guard !characteristics.isEmpty else {
                fail("No accessible Bluetooth characteristics. Check pairing and radio firmware.", code: "missing")
                central.cancelPeripheralConnection(p)
                return
            }
            let payload = max(20, min(512, p.maximumWriteValueLength(for: .withoutResponse)))
            connectingID = nil
            finish(["ev": "connected", "id": p.identifier.uuidString, "name": p.name ?? "",
                    "mtu": payload + 3, "services": (p.services ?? []).map { uuidString($0.uuid) }, "paired": false])
        }
    }

    func peripheral(_ p: CBPeripheral, didUpdateNotificationStateFor c: CBCharacteristic, error: Error?) {
        guard peripheral === p, command == "subscribe", expectedKey == characteristicKey(c) else { return }
        if let error = error { fail(error) }
        else if c.isNotifying { finish() }
        else { fail("Radio did not enable notifications") }
    }

    func peripheral(_ p: CBPeripheral, didUpdateValueFor c: CBCharacteristic, error: Error?) {
        guard peripheral === p else { return }
        if command == "read", expectedKey == characteristicKey(c) {
            if let error = error { fail(error) }
            else { finish(["ev": "value", "data": (c.value ?? Data()).base64EncodedString()]) }
        } else if error == nil, c.isNotifying, let service = c.service {
            emit(["ev": "notify", "service": uuidString(service.uuid), "char": uuidString(c.uuid),
                  "data": (c.value ?? Data()).base64EncodedString()])
        }
    }

    func peripheral(_ p: CBPeripheral, didWriteValueFor c: CBCharacteristic, error: Error?) {
        guard peripheral === p, command == "write", expectedKey == characteristicKey(c) else { return }
        if let error = error { fail(error) } else { finish() }
    }

    func peripheralIsReady(toSendWriteWithoutResponse p: CBPeripheral) {
        guard peripheral === p, let (c, data) = waitingWrite, p.canSendWriteWithoutResponse else { return }
        p.writeValue(data, for: c, type: .withoutResponse)
        finish()
    }
}

if CommandLine.arguments.contains("--self-test") {
    precondition(uuidString(CBUUID(string: "FE59")) == "0000fe59-0000-1000-8000-00805f9b34fb")
    precondition(uuidString(CBUUID(string: "12345678")) == "12345678-0000-1000-8000-00805f9b34fb")
    precondition(uuidString(CBUUID(string: "6ba1b218-15a8-461f-9fa8-5dcae273eafd")) == "6ba1b218-15a8-461f-9fa8-5dcae273eafd")
    precondition(adapterProblem(.unauthorized).code == "permission")
    precondition(adapterProblem(.poweredOff).code == "powered_off")
    precondition(adapterProblem(.unsupported).code == "unsupported")
    precondition(adapterProblem(.resetting).code == "resetting")
    precondition(adapterProblem(.unknown).code == "not_ready")
    emit(["ev": "selftest", "ok": true])
    exit(0)
}
let helper = Helper()
emit(["ev": "ready", "version": 1])
DispatchQueue.global(qos: .userInitiated).async {
    while let line = readLine() {
        guard let data = line.data(using: .utf8),
              let object = (try? JSONSerialization.jsonObject(with: data)) as? JSON else { continue }
        DispatchQueue.main.async { helper.handle(object) }
    }
    DispatchQueue.main.async { helper.handle(["cmd": "quit"]) }
}
dispatchMain()
