using System;
using System.Collections.Generic;
using System.Linq;
using System.Text;
using System.Threading.Tasks;

internal static class Checks
{
    static void Check(bool result, string name)
    {
        if (!result) throw new InvalidOperationException(name);
    }

    [STAThread]
    static int Main()
    {
        try
        {
            Frames();
            Playback();
            Reconnect().GetAwaiter().GetResult();
            Switches();
            return 0;
        }
        catch (Exception e) { Console.Error.WriteLine(e); return 1; }
    }

    static void Frames()
    {
        var bike = new Bike();
        Check(Bike.Id(10).ToString() == "0a10676e-6972-6565-6e69-676e4543544f", "Controls UUID");
        Check(bike.Packet.Length == 26 && bike.Packet.Skip(17).Take(3).All(b => b == 255), "Switch baseline");
        var status = new byte[55];
        Check(!bike.Receive(2, new byte[54]) && !bike.HasStatus, "Short status");
        status[0] = 0xCF;
        Check(!bike.Receive(2, status) && !bike.HasStatus, "Invalid volume");
        status[0] = 0xD7;
        status[1] = 24;
        bike.Receive(2, status);
        Check(bike.Volume == 7 && bike.Battery == 3, "Telemetry");
        for (int target = 6; target >= 1; target--)
            Check(bike.Press("Down")[0] == target && bike.Packet[0] == 0, "Volume and release");
        Check(bike.Press("Down") == null, "No accidental mute");
        Check(bike.Press("Up")[0] == 2, "Volume reversal");
        for (int target = 3; target <= 10; target++)
            Check(bike.Press("Up")[0] == target, "Volume up");
        Check(bike.Press("Up") == null, "Maximum volume");
        Check(bike.Press("Set")[6] == 1, "Play");
        var track = new byte[105];
        Check(!bike.Receive(6, track) && !bike.Receive(6, status) && !bike.HasMedia, "Invalid media");
        track[0] = 1;
        track[1] = 4;
        Encoding.UTF8.GetBytes("Ride").CopyTo(track, 2);
        track[101] = 8;
        track[102] = 1;
        track[103] = 12;
        track[104] = 2;
        bike.Receive(6, track);
        Check(bike.Playing && bike.Title == "Ride" && bike.Duration == 268 && bike.Position == 8, "Media");
        Check(bike.Press("Set")[7] == 1 && bike.Press("Set")[7] == 0, "Pause toggle");
        Check(bike.Press("Next")[8] == 1 && bike.Press("Previous")[9] == 1, "Skip");
    }

    const string Status = "100.00 23.00\nlevel: 57\nMax: 15\nstreamVolume:3\n";

    static void Playback()
    {
        var usb = UsbController.Parse(Status +
            "state=PlaybackState {state=3, position=4000, updated=98000, actions=1}\nmetadata: size=9, description=Ride, Artist, Album");
        Check(usb.Playing && usb.Volume == 3 && usb.MaxVolume == 15 && usb.Position == 6 && usb.Title == "Ride", "USB legacy");
        usb = UsbController.Parse("10.00 0\nvolume is 50 in range [0..150]\nstate=PlaybackState {state=PAUSED(2), position=8000, updated=2000}");
        Check(!usb.Playing && usb.HasMedia && usb.Position == 8 && usb.Volume == 50 && usb.MaxVolume == 150, "USB modern");
        usb = UsbController.Parse(Status + "state=PlaybackState {state=2, position=9000}\n" +
            "state=PlaybackState {state=PLAYING(3), position=-1, updated=2000}\nmetadata: null");
        Check(usb.Playing && usb.Title == "" && usb.Position == 0, "Prefer playing session with unknown position");
        Check(!UsbController.Parse(Status).HasMedia, "No player");
    }

    static async Task Reconnect()
    {
        using (var missing = new UsbController(args => { throw new System.ComponentModel.Win32Exception(2); }))
        {
            await missing.Refresh();
            Check(!missing.Ready && missing.LastEvent.Contains("adb.exe"), "Missing ADB");
        }
        var pending = new TaskCompletionSource<string>();
        var commands = new List<string>();
        bool authorized = false;
        int discoveries = 0;
        Task<string> snapshot = Task.FromResult(Status);
        var link = new UsbController(args => {
            if (args == "-d get-serialno")
            {
                discoveries++;
                if (!authorized) throw new InvalidOperationException("device unauthorized");
                return Task.FromResult("phone1\n");
            }
            Check(args.StartsWith("-s phone1 shell "), "USB target");
            if (args.Contains("/proc/uptime")) return snapshot;
            commands.Add(args);
            return commands.Count == 1 ? pending.Task : Task.FromResult("");
        });
        await link.Refresh();
        Check(!link.Ready && link.LastEvent.Contains("allow USB debugging"), "USB authorization prompt");
        authorized = true;
        await link.Refresh();
        Check(link.Ready && link.LastEvent == "USB connected", "USB authorization recovery");
        var first = link.Send("Up");
        var queued = link.Send("Next");
        var oldStatus = new TaskCompletionSource<string>();
        snapshot = oldStatus.Task;
        var refresh = link.Refresh();
        Check(commands.Count == 1, "Serialize commands");
        pending.SetException(new TimeoutException("USB timed out"));
        await Task.WhenAll(first, queued);
        oldStatus.SetResult(Status);
        await refresh;
        Check(!link.Ready && link.Sent == 0 && commands.Count == 1, "Discard queued input on disconnect");
        snapshot = Task.FromResult("");
        await link.Refresh();
        Check(!link.Ready && !link.Bike.HasStatus, "Reject empty status");
        snapshot = Task.FromResult(Status);
        await link.Refresh();
        Check(link.Ready && discoveries == 2 && link.LastEvent == "USB connected", "Reconnect to the original device");
        await link.Send("Set");
        link.Dispose();
        await link.Send("Down");
        Check(!link.Ready && commands.Count == 2 && commands[1].Contains("dispatch play-pause") && link.Sent == 1, "Stop USB");
    }

    static void Switches()
    {
        var meter = new Instrument();
        Check(!meter.Navigate("Set"), "Music sends SET to the phone");
        Check(meter.Navigate("Back") && meter.Menu, "Back opens local menu");
        Check(meter.Navigate("Down") && meter.Navigate("Set") && meter.PhonePage && !meter.Menu, "Select phone");
        Check(meter.Navigate("Set") && !meter.PhonePage, "Return to music");
        Check(meter.Navigate("Back") && meter.Navigate("Back") && !meter.Menu, "Back closes menu");
        Check(!meter.Navigate("Up") && !meter.Navigate("Previous"), "Music switches reach the transport");
        var commands = new List<string>();
        var link = new UsbController(args => {
            if (args == "-d get-serialno") return Task.FromResult("phone2");
            if (args.Contains("/proc/uptime")) return Task.FromResult(Status);
            commands.Add(args);
            return Task.FromResult("");
        });
        link.Refresh().GetAwaiter().GetResult();
        var dashboard = new Dashboard(link);
        dashboard.Begin("Up");
        dashboard.End("Up", false);
        dashboard.Hold();
        Check(commands.Count == 0, "Cancelled press");
        foreach (var key in new[] { "Down", "Up" })
        {
            for (int i = 0; i < 5; i++)
            {
                dashboard.Begin(key);
                dashboard.End(key, true);
            }
            dashboard.Begin(key);
            dashboard.Hold();
            dashboard.Hold();
            dashboard.End(key, true);
        }
        Check(commands.Count == 12 && commands.Take(5).All(s => s.Contains("adj lower")) &&
            commands.Skip(6).Take(5).All(s => s.Contains("adj raise")), "One step per tap");
        Check(commands[5].Contains("dispatch previous") && commands[11].Contains("dispatch next"), "One skip per hold");
        link.Dispose();
    }
}
