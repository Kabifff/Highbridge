// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
//
// Highbridge Bluetooth helper for Windows.
//
// Java has no Bluetooth LE support on Windows, so the Highbridge desktop app starts this small program and
// talks to it through standard input and output, one JSON object per line. It uses the Bluetooth LE API that
// is built into Windows 10 and 11 (Windows.Devices.Bluetooth).
//
// Commands (in):  {"req":1,"cmd":"scan","seconds":10}   {"req":2,"cmd":"connect","id":"AA:BB:..","pin":"123456"}
//                 {"req":3,"cmd":"subscribe","service":"..","char":".."}   {"req":4,"cmd":"write","service":"..","char":"..","data":"<base64>"}
//                 {"req":5,"cmd":"read","service":"..","char":".."}   {"req":6,"cmd":"disconnect"}   {"cmd":"quit"}
// Events (out):   ready, device, scanDone, connected, notify, value, ok, error, disconnected, noadapter
//
// Started as "HighbridgeBle.exe --toasts <app id> [icon.png]" it shows Highbridge's Windows notifications instead
// (see Toasts.cs).

using System.Text;
using System.Text.Json.Nodes;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Advertisement;
using Windows.Devices.Bluetooth.GenericAttributeProfile;
using Windows.Devices.Enumeration;
using Windows.Security.Cryptography;

namespace Highbridge.Ble;

internal static class Program
{
    private static readonly object OutLock = new();
    private static readonly SemaphoreSlim Gate = new(1, 1);
    private static BluetoothLEDevice? _device;
    private static GattSession? _session;
    private static readonly Dictionary<Guid, GattDeviceService> Services = new();
    private static readonly Dictionary<(Guid, Guid), GattCharacteristic> Chars = new();
    private static readonly HashSet<(Guid, Guid)> Subscribed = new();
    private static BluetoothLEAdvertisementWatcher? _watcher;
    private static readonly Dictionary<ulong, (string Name, long SentMs)> Seen = new();

    private static void Send(JsonObject o)
    {
        var s = o.ToJsonString();
        lock (OutLock) { Console.Out.WriteLine(s); Console.Out.Flush(); }
    }

    private static void Ok(int req) => Send(new JsonObject { ["ev"] = "ok", ["req"] = req });

    private static async Task<int> Main(string[] args)
    {
        Console.InputEncoding = new UTF8Encoding(false);
        Console.OutputEncoding = new UTF8Encoding(false);
        if (args.Length > 0 && args[0] == "--toasts") return await Toasts.Run(args);
        Send(new JsonObject { ["ev"] = "ready", ["version"] = 1 });
        try
        {
            var adapter = await BluetoothAdapter.GetDefaultAsync();
            if (adapter == null || !adapter.IsLowEnergySupported)
                Send(new JsonObject { ["ev"] = "noadapter", ["message"] = "This PC has no Bluetooth LE adapter, or Bluetooth is turned off." });
        }
        catch (Exception e) { Send(new JsonObject { ["ev"] = "noadapter", ["message"] = e.Message }); }

        string? line;
        while ((line = await Console.In.ReadLineAsync()) != null)
        {
            JsonObject? cmd;
            try { cmd = JsonNode.Parse(line) as JsonObject; } catch { continue; }
            if (cmd == null) continue;
            if (cmd["cmd"]?.GetValue<string>() == "quit") break;
            _ = Task.Run(() => Handle(cmd));
        }
        Cleanup();
        return 0;
    }

    private static async Task Handle(JsonObject c)
    {
        var req = c["req"]?.GetValue<int>() ?? 0;
        var name = c["cmd"]?.GetValue<string>() ?? "";
        try
        {
            switch (name)
            {
                case "scan":
                    await StartScan(c["seconds"]?.GetValue<int>() ?? 10);
                    Ok(req);
                    break;
                case "stopScan":
                    _watcher?.Stop();
                    Ok(req);
                    break;
                case "connect":
                    await Gate.WaitAsync();
                    try { await Connect(req, ParseAddress(c["id"]!.GetValue<string>()), c["pin"]?.GetValue<string>() ?? "", c["pair"]?.GetValue<bool>() ?? true); }
                    finally { Gate.Release(); }
                    break;
                case "subscribe":
                    await Gate.WaitAsync();
                    try { await Subscribe(c["service"]!.GetValue<string>(), c["char"]!.GetValue<string>()); Ok(req); }
                    finally { Gate.Release(); }
                    break;
                case "write":
                    await Gate.WaitAsync();
                    try { await Write(c["service"]!.GetValue<string>(), c["char"]!.GetValue<string>(), Convert.FromBase64String(c["data"]!.GetValue<string>())); Ok(req); }
                    finally { Gate.Release(); }
                    break;
                case "read":
                    await Gate.WaitAsync();
                    try
                    {
                        var data = await Read(c["service"]!.GetValue<string>(), c["char"]!.GetValue<string>());
                        Send(new JsonObject { ["ev"] = "value", ["req"] = req, ["data"] = Convert.ToBase64String(data) });
                    }
                    finally { Gate.Release(); }
                    break;
                case "disconnect":
                    await Gate.WaitAsync();
                    try { Cleanup(); Ok(req); } finally { Gate.Release(); }
                    break;
                default:
                    throw new Exception("Unknown command " + name);
            }
        }
        catch (BleException e) { Send(new JsonObject { ["ev"] = "error", ["req"] = req, ["message"] = e.Message, ["code"] = e.Code }); }
        catch (Exception e) { Send(new JsonObject { ["ev"] = "error", ["req"] = req, ["message"] = e.Message }); }
    }

    private sealed class BleException(string message, string code = "") : Exception(message)
    {
        public string Code { get; } = code;
    }

    private static ulong ParseAddress(string id) => Convert.ToUInt64(id.Replace(":", "").Replace("-", ""), 16);

    private static string FormatAddress(ulong a) =>
        string.Join(":", Enumerable.Range(0, 6).Select(i => ((a >> (40 - 8 * i)) & 0xFF).ToString("X2")));

    private static long NowMs() => DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    // ---------- Scanning ----------

    private static async Task StartScan(int seconds)
    {
        _watcher?.Stop();
        lock (Seen) Seen.Clear();

        // Radios already paired with Windows may not be advertising while idle, so list them too.
        try
        {
            var paired = await DeviceInformation.FindAllAsync(BluetoothLEDevice.GetDeviceSelectorFromPairingState(true));
            foreach (var info in paired)
            {
                using var d = await BluetoothLEDevice.FromIdAsync(info.Id);
                if (d == null) continue;
                Send(new JsonObject
                {
                    ["ev"] = "device", ["id"] = FormatAddress(d.BluetoothAddress), ["name"] = d.Name ?? "",
                    ["paired"] = true, ["services"] = new JsonArray(),
                });
            }
        }
        catch { /* Not fatal: the live scan below still runs. */ }

        var w = new BluetoothLEAdvertisementWatcher { ScanningMode = BluetoothLEScanningMode.Active };
        w.Received += (_, a) =>
        {
            var nm = a.Advertisement.LocalName ?? "";
            var now = NowMs();
            lock (Seen)
            {
                if (Seen.TryGetValue(a.BluetoothAddress, out var prev) && (nm.Length == 0 || prev.Name == nm) && now - prev.SentMs < 3000) return;
                Seen[a.BluetoothAddress] = (nm.Length > 0 ? nm : prev.Name ?? "", now);
                nm = Seen[a.BluetoothAddress].Name;
            }
            var uuids = new JsonArray();
            foreach (var g in a.Advertisement.ServiceUuids) uuids.Add(g.ToString());
            Send(new JsonObject
            {
                ["ev"] = "device", ["id"] = FormatAddress(a.BluetoothAddress), ["name"] = nm,
                ["rssi"] = a.RawSignalStrengthInDBm, ["services"] = uuids, ["paired"] = false,
            });
        };
        w.Stopped += (_, a) => Send(new JsonObject { ["ev"] = "scanDone", ["error"] = a.Error.ToString() });
        _watcher = w;
        w.Start();
        _ = Task.Delay(Math.Clamp(seconds, 2, 60) * 1000).ContinueWith(_ => { if (_watcher == w) w.Stop(); });
    }

    // ---------- Connecting ----------

    // pair = false for firmware updaters (an nRF52 bootloader or the ESP32 OTA loader), which don't pair.
    private static async Task Connect(int req, ulong address, string pin, bool pair = true)
    {
        _watcher?.Stop();
        Cleanup();
        try
        {
            var dev = await BluetoothLEDevice.FromBluetoothAddressAsync(address)
                      ?? throw new BleException("Radio not found. Make sure it is turned on and nearby.");
            _device = dev;
            dev.ConnectionStatusChanged += (d, _) =>
            {
                if (d.ConnectionStatus == BluetoothConnectionStatus.Disconnected && _device == d)
                    Send(new JsonObject { ["ev"] = "disconnected" });
            };

            var pairing = dev.DeviceInformation.Pairing;
            if (pair && !pairing.IsPaired && pairing.CanPair)
            {
                var needsPin = false;
                void OnPairing(DeviceInformationCustomPairing s, DevicePairingRequestedEventArgs a)
                {
                    if (a.PairingKind != DevicePairingKinds.ProvidePin) a.Accept();
                    else if (pin.Length > 0) a.Accept(pin);
                    else needsPin = true; // leave it unanswered so pairing ends, then ask for the PIN
                }
                var custom = pairing.Custom;
                custom.PairingRequested += OnPairing;
                try
                {
                    var res = await custom.PairAsync(
                        DevicePairingKinds.ConfirmOnly | DevicePairingKinds.ProvidePin | DevicePairingKinds.ConfirmPinMatch | DevicePairingKinds.DisplayPin,
                        DevicePairingProtectionLevel.Encryption);
                    if (needsPin)
                        throw new BleException("This radio needs its Bluetooth PIN. Type the PIN shown on the radio (often 123456) and connect again.", "auth");
                    if (res.Status != DevicePairingResultStatus.Paired && res.Status != DevicePairingResultStatus.AlreadyPaired)
                        throw new BleException($"Pairing failed ({res.Status}). Check the PIN on the radio's screen and try again.", "pair");
                }
                finally { custom.PairingRequested -= OnPairing; }
            }

            _session = await GattSession.FromDeviceIdAsync(dev.BluetoothDeviceId);
            _session.MaintainConnection = true;

            GattDeviceServicesResult sr = await dev.GetGattServicesAsync(BluetoothCacheMode.Uncached);
            for (var tries = 0; sr.Status != GattCommunicationStatus.Success && tries < 2; tries++)
            {
                await Task.Delay(800);
                sr = await dev.GetGattServicesAsync(tries == 0 ? BluetoothCacheMode.Uncached : BluetoothCacheMode.Cached);
            }
            if (dev.DeviceInformation.Pairing.IsPaired && (sr.Status == GattCommunicationStatus.AccessDenied || NeedsPairing(sr.ProtocolError)))
                throw new BleException("Windows has a stale pairing with this radio. Remove the radio in Windows Bluetooth settings (Bluetooth & devices), then connect again so Highbridge can pair with it.", "pair");
            if (sr.Status != GattCommunicationStatus.Success)
                throw new BleException(Describe("Couldn't read the radio's services", sr.Status, sr.ProtocolError), Code(sr.Status, sr.ProtocolError));

            var list = new JsonArray();
            foreach (var s in sr.Services)
            {
                Services[s.Uuid] = s;
                list.Add(s.Uuid.ToString());
                try { await s.OpenAsync(GattSharingMode.SharedReadAndWrite); } catch { /* older Windows builds */ }
            }
            Send(new JsonObject
            {
                ["ev"] = "connected", ["req"] = req, ["id"] = FormatAddress(address), ["name"] = dev.Name ?? "",
                ["mtu"] = _session.MaxPduSize, ["services"] = list, ["paired"] = dev.DeviceInformation.Pairing.IsPaired,
            });
        }
        catch
        {
            Cleanup();
            throw;
        }
    }

    private static async Task<GattCharacteristic> Char(string svc, string ch)
    {
        var sg = Guid.Parse(svc);
        var cg = Guid.Parse(ch);
        if (Chars.TryGetValue((sg, cg), out var known)) return known;
        if (_device == null) throw new BleException("Not connected");
        if (!Services.TryGetValue(sg, out var s)) throw new BleException($"This radio doesn't have the service {svc}.", "missing");
        var r = await s.GetCharacteristicsForUuidAsync(cg, BluetoothCacheMode.Uncached);
        if (r.Status != GattCommunicationStatus.Success || r.Characteristics.Count == 0)
            r = await s.GetCharacteristicsForUuidAsync(cg, BluetoothCacheMode.Cached);
        if (r.Status != GattCommunicationStatus.Success)
            throw new BleException(Describe("Couldn't open " + ch, r.Status, r.ProtocolError), Code(r.Status, r.ProtocolError));
        if (r.Characteristics.Count == 0) throw new BleException($"Characteristic {ch} not found. Remove the radio in Windows Bluetooth settings and pair again.", "missing");
        Chars[(sg, cg)] = r.Characteristics[0];
        return r.Characteristics[0];
    }

    private static async Task Subscribe(string svc, string ch)
    {
        var c = await Char(svc, ch);
        var key = (c.Service.Uuid, c.Uuid);
        if (!Subscribed.Contains(key))
        {
            c.ValueChanged += (s, a) =>
            {
                CryptographicBuffer.CopyToByteArray(a.CharacteristicValue, out byte[]? data);
                Send(new JsonObject { ["ev"] = "notify", ["service"] = svc, ["char"] = ch, ["data"] = Convert.ToBase64String(data ?? []) });
            };
            Subscribed.Add(key);
        }
        var mode = c.CharacteristicProperties.HasFlag(GattCharacteristicProperties.Notify)
            ? GattClientCharacteristicConfigurationDescriptorValue.Notify
            : GattClientCharacteristicConfigurationDescriptorValue.Indicate;
        var r = await c.WriteClientCharacteristicConfigurationDescriptorWithResultAsync(mode);
        if (r.Status != GattCommunicationStatus.Success)
            throw new BleException(Describe("Couldn't turn on notifications", r.Status, r.ProtocolError), Code(r.Status, r.ProtocolError));
    }

    private static async Task Write(string svc, string ch, byte[] data)
    {
        var c = await Char(svc, ch);
        var option = c.CharacteristicProperties.HasFlag(GattCharacteristicProperties.Write)
            ? GattWriteOption.WriteWithResponse
            : GattWriteOption.WriteWithoutResponse;
        var r = await c.WriteValueWithResultAsync(CryptographicBuffer.CreateFromByteArray(data), option);
        if (r.Status != GattCommunicationStatus.Success)
            throw new BleException(Describe("Write failed", r.Status, r.ProtocolError), Code(r.Status, r.ProtocolError));
    }

    private static async Task<byte[]> Read(string svc, string ch)
    {
        var c = await Char(svc, ch);
        var r = await c.ReadValueAsync(BluetoothCacheMode.Uncached);
        if (r.Status != GattCommunicationStatus.Success)
            throw new BleException(Describe("Read failed", r.Status, r.ProtocolError), Code(r.Status, r.ProtocolError));
        if (r.Value == null || r.Value.Length == 0) return [];
        CryptographicBuffer.CopyToByteArray(r.Value, out byte[]? data);
        return data ?? [];
    }

    // ATT errors 0x05, 0x08 and 0x0F mean the radio wants to be paired (with its PIN) first.
    private static bool NeedsPairing(byte? protocolError) => protocolError is 0x05 or 0x08 or 0x0F;

    private static string Code(GattCommunicationStatus status, byte? protocolError) =>
        NeedsPairing(protocolError) || status == GattCommunicationStatus.AccessDenied ? "auth" :
        status == GattCommunicationStatus.Unreachable ? "unreachable" : "";

    private static string Describe(string what, GattCommunicationStatus status, byte? protocolError)
    {
        if (NeedsPairing(protocolError) || status == GattCommunicationStatus.AccessDenied)
            return what + ": the radio needs to be paired. Enter its PIN and connect again.";
        if (status == GattCommunicationStatus.Unreachable)
            return what + ": the radio is out of range or connected to another device.";
        return protocolError != null ? $"{what} ({status}, error 0x{protocolError:X2})" : $"{what} ({status})";
    }

    private static void Cleanup()
    {
        foreach (var s in Services.Values) { try { s.Dispose(); } catch { } }
        Services.Clear();
        Chars.Clear();
        Subscribed.Clear();
        try { _session?.Dispose(); } catch { }
        _session = null;
        var d = _device;
        _device = null;
        try { d?.Dispose(); } catch { }
    }
}
