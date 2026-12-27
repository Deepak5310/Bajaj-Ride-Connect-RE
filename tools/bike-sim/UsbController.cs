using System;
using System.ComponentModel;
using System.Diagnostics;
using System.Globalization;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading.Tasks;

// USB uses Android's media session. It does not exercise the BLE decoder.
internal sealed class UsbController : Controller
{
    const string Snapshot = "cat /proc/uptime; dumpsys battery | grep 'level:'; " +
        "cmd media_session volume --stream 3 --get; dumpsys audio | grep -A 7 '^- STREAM_MUSIC:'; " +
        "dumpsys media_session | grep -E 'state=PlaybackState|metadata: (size=|null)' || true";
    readonly Func<string, Task<string>> adb;
    string serial;

    public UsbController() : this(RunAdb) { }
    internal UsbController(Func<string, Task<string>> adb) { this.adb = adb; }

    Task<string> Shell(string command) { return adb("-s " + serial + " shell \"" + command + "\""); }

    static Task<string> RunAdb(string arguments)
    {
        return Task.Run(() => {
            var info = new ProcessStartInfo("adb.exe", arguments) {
                UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true,
                RedirectStandardError = true, StandardOutputEncoding = Encoding.UTF8
            };
            using (var proc = Process.Start(info))
            {
                var output = proc.StandardOutput.ReadToEndAsync();
                var errors = proc.StandardError.ReadToEndAsync();
                if (!proc.WaitForExit(5000))
                {
                    proc.Kill();
                    throw new TimeoutException("USB connection timed out");
                }
                if (proc.ExitCode != 0) throw new InvalidOperationException(errors.Result.Trim());
                return output.Result;
            }
        });
    }

    static int Number(string data, string pattern)
    {
        int value;
        return int.TryParse(Regex.Match(data, pattern).Groups[1].Value, out value) ? value : -1;
    }

    internal static Bike Parse(string data)
    {
        double uptime;
        if (!double.TryParse(data.Split(' ')[0], NumberStyles.AllowDecimalPoint, CultureInfo.InvariantCulture, out uptime))
            throw new FormatException("Cannot read Android status");
        var bike = new Bike { HasStatus = true, Receipt = "Android media session  /  USB" };
        var sessions = Regex.Split(data, @"state=PlaybackState\s*\{state=");
        string status = sessions[0];
        int battery = Number(status, @"level:\s*(\d+)");
        bike.Battery = battery < 0 ? -1 : Math.Min(4, battery / 20);
        bike.Volume = Number(status, @"(?:volume is |streamVolume:\s*)(\d+)");
        bike.MaxVolume = Number(status, @"(?:\.\.|Max:\s*)(\d+)");
        if (battery < 0 && bike.Volume < 0) throw new FormatException("No battery or volume data");
        if (bike.MaxVolume <= 0) bike.MaxVolume = 10;
        if (bike.Volume > bike.MaxVolume) bike.Volume = -1;
        foreach (string session in sessions)
        {
            var state = Regex.Match(session, @"^(?:PLAYING\(|PAUSED\()?([23])\)?,\s*position=(-?\d+)");
            if (!state.Success || (bike.HasMedia && state.Groups[1].Value == "2")) continue;
            bike.HasMedia = true;
            bike.Playing = state.Groups[1].Value == "3";
            var description = Regex.Match(session, @"description=([^\r\n]+)").Groups[1].Value.Split(',');
            bike.Title = description[0].Trim();
            bike.Artist = description.Length > 1 ? description[1].Trim() : "";
            long position, updated;
            long.TryParse(state.Groups[2].Value, out position);
            long.TryParse(Regex.Match(session, @"updated=(\d+)").Groups[1].Value, out updated);
            if (bike.Playing && position >= 0 && updated > 0 && uptime * 1000 > updated) position += (long)(uptime * 1000) - updated;
            bike.Position = (int)Math.Max(0, position / 1000);
            if (bike.Playing) break;
        }
        return bike;
    }

    public override async Task Start()
    {
        State = "Connecting to Android";
        await Refresh();
        Poll();
    }

    async void Poll()
    {
        while (!stopped)
        {
            await Task.Delay(Ready ? 1200 : 3000);
            if (!stopped) await Refresh();
        }
    }

    internal async Task Refresh()
    {
        if (stopped) return;
        int attempt = session;
        try
        {
            if (serial == null)
            {
                string id = (await adb("-d get-serialno")).Trim();
                if (stopped) return;
                if (id == "unknown" || !Regex.IsMatch(id, @"^[A-Za-z0-9_.:-]+$"))
                    throw new InvalidOperationException("Connect one USB phone");
                serial = id;
            }
            string data = await Shell(Snapshot);
            if (stopped || attempt != session) return;
            if (!Ready) LastEvent = "USB connected";
            Bike = Parse(data);
            State = "USB connected";
            MarkStatus();
        }
        catch (Exception e) { if (!stopped && attempt == session) OnFailure(e); }
    }

    protected override void OnFailure(Exception error)
    {
        session++;
        Bike = new Bike();
        State = serial == null ? "Waiting for USB" : "Reconnect the same phone";
        string message = error.Message;
        if (error is Win32Exception) message = "Add adb.exe to PATH and restart the simulator";
        else if (message.Contains("unauthorized")) message = "Unlock the phone and allow USB debugging";
        else if (message.Contains("more than one")) message = "Connect only one USB phone";
        LastEvent = message.Split('\r', '\n')[0];
    }

    protected override async Task<bool> Transmit(string button)
    {
        string command;
        switch (button)
        {
            case "Up": command = "volume --stream 3 --adj raise --show"; break;
            case "Down": command = "volume --stream 3 --adj lower --show"; break;
            case "Set": command = "dispatch play-pause"; break;
            case "Next": command = "dispatch next"; break;
            case "Previous": command = "dispatch previous"; break;
            default: throw new ArgumentException("Unknown switch");
        }
        await Shell("cmd media_session " + command);
        return true;
    }
}
