// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kabifff and the Highbridge contributors
//
// Highbridge's Windows notifications, with a reply box for messages.
//
// Java can only show plain balloon notifications, so the desktop app starts "HighbridgeBle.exe --toasts <app id> [icon]"
// once and sends it one JSON object per line:
//   {"cmd":"show","title":"..","text":"..","conv":"MESHCORE:dm:ab12","reply":true,"replyHint":"Reply","send":"Send"}
//   {"cmd":"quit"}
// Clicks and replies come back the same way:
//   {"ev":"activated","conv":"..","action":"open"}   {"ev":"activated","conv":"..","action":"reply","text":".."}
// When Highbridge closes, its notifications are taken out of the notification center, since nothing would be
// listening for a click on them any more.

using System.Security;
using System.Text.Json.Nodes;
using Microsoft.Win32;
using Windows.Data.Xml.Dom;
using Windows.UI.Notifications;

namespace Highbridge.Ble;

internal static class Toasts
{
    private static readonly object OutLock = new();
    // Windows only raises Activated on a notification object that is still alive.
    private static readonly LinkedList<ToastNotification> Live = new();

    private static void Send(JsonObject o)
    {
        var s = o.ToJsonString();
        lock (OutLock) { Console.Out.WriteLine(s); Console.Out.Flush(); }
    }

    public static async Task<int> Run(string[] args)
    {
        var appId = args.Length > 1 ? args[1] : "StPaulRadioAuthority.Highbridge";
        var icon = args.Length > 2 ? args[2] : null;
        // An app that isn't from the Store names itself to Windows here, so its notifications say "Highbridge".
        try
        {
            using var key = Registry.CurrentUser.CreateSubKey($@"Software\Classes\AppUserModelId\{appId}");
            key.SetValue("DisplayName", "Highbridge");
            if (!string.IsNullOrEmpty(icon) && File.Exists(icon)) key.SetValue("IconUri", icon);
        }
        catch { /* notifications still show, with a plainer name */ }

        ToastNotifier notifier;
        try { notifier = ToastNotificationManager.CreateToastNotifier(appId); }
        catch (Exception e) { Send(new JsonObject { ["ev"] = "error", ["message"] = e.Message }); return 1; }
        Send(new JsonObject { ["ev"] = "ready", ["version"] = 1 });

        string? line;
        while ((line = await Console.In.ReadLineAsync()) != null)
        {
            JsonObject? o;
            try { o = JsonNode.Parse(line) as JsonObject; } catch { continue; }
            var cmd = (string?)o?["cmd"];
            if (cmd == "quit") break;
            if (cmd != "show" || o == null) continue;
            try { Show(notifier, o); }
            catch (Exception e) { Send(new JsonObject { ["ev"] = "error", ["message"] = e.Message }); }
        }
        try { ToastNotificationManager.History.Clear(appId); } catch { }
        return 0;
    }

    private static string X(string? s) => SecurityElement.Escape(s ?? "") ?? "";

    private static void Show(ToastNotifier notifier, JsonObject o)
    {
        var conv = (string?)o["conv"] ?? "";
        var reply = (bool?)o["reply"] == true;
        var xml = $"<toast launch=\"open\"><visual><binding template=\"ToastGeneric\">" +
                  $"<text>{X((string?)o["title"])}</text><text>{X((string?)o["text"])}</text></binding></visual>";
        if (reply)
            xml += $"<actions><input id=\"reply\" type=\"text\" placeHolderContent=\"{X((string?)o["replyHint"] ?? "Reply")}\"/>" +
                   $"<action content=\"{X((string?)o["send"] ?? "Send")}\" arguments=\"reply\" hint-inputId=\"reply\" activationType=\"foreground\"/></actions>";
        xml += "</toast>";
        var doc = new XmlDocument();
        doc.LoadXml(xml);
        var toast = new ToastNotification(doc) { ExpiresOnReboot = true };
        // One notification per chat: a newer message replaces the older one.
        if (conv.Length > 0) { toast.Tag = Tag(conv); toast.Group = "chats"; }
        toast.Activated += (_, e) =>
        {
            var a = e as ToastActivatedEventArgs;
            var o2 = new JsonObject { ["ev"] = "activated", ["conv"] = conv, ["action"] = a?.Arguments == "reply" ? "reply" : "open" };
            if (a?.UserInput != null && a.UserInput.TryGetValue("reply", out var t) && t is string text) o2["text"] = text;
            Send(o2);
        };
        lock (Live) { Live.AddLast(toast); while (Live.Count > 100) Live.RemoveFirst(); }
        notifier.Show(toast);
    }

    // Windows allows tags of up to 64 characters.
    private static string Tag(string conv) =>
        conv.Length <= 64 ? conv : Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(System.Text.Encoding.UTF8.GetBytes(conv)))[..64];
}
