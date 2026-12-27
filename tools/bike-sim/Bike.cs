using System;
using System.Text;

// 26-byte switch profile from the app's ControlReplayTest recording.
internal sealed class Bike
{
    public static Guid Id(int channel)
    {
        return new Guid(channel.ToString("x2") + "10676e-6972-6565-6e69-676e4543544f");
    }

    public int Volume, Battery, Position, Duration, MaxVolume = 10;
    public bool Playing, HasStatus, HasMedia;
    public string Title = "", Artist = "";
    public string Receipt = "Waiting for phone data";
    public readonly byte[] Packet = new byte[26];

    public Bike() { Packet[17] = Packet[18] = Packet[19] = 255; }

    static string Field(byte[] data, int index)
    {
        return Encoding.UTF8.GetString(data, index + 1, Math.Min(32, (int)data[index]));
    }

    public bool Receive(int channel, byte[] data)
    {
        if (channel == 2 && data.Length == 55)
        {
            int volume = data[0] & 15, battery = (data[1] >> 3) & 7;
            if (volume > 10 || battery > 4) return false;
            Volume = volume;
            Battery = battery;
            HasStatus = true;
            Receipt = String.Format("Phone receipts    Play {0}     Pause {1}     Next {2}     Prev {3}", data[7], data[8], data[9], data[10]);
            return true;
        }
        if (channel == 6 && data.Length == 105 && data[0] == 1)
        {
            Title = Field(data, 1);
            Artist = Field(data, 34);
            Position = data[100] * 256 + data[101];
            Duration = data[102] * 256 + data[103];
            Playing = data[104] == 2;
            HasMedia = true;
            return true;
        }
        return false;
    }

    public byte[] Press(string button)
    {
        switch (button)
        {
            case "Up":
            case "Down":
                int level = Volume + (button == "Up" ? 1 : -1);
                if (!HasStatus || level < 1 || level > 10) return null;
                Packet[0] = (byte)level;
                Volume = level;
                break;
            case "Set": Packet[Playing ? 7 : 6] ^= 1; break;
            case "Next": Packet[8] ^= 1; break;
            case "Previous": Packet[9] ^= 1; break;
            default: throw new ArgumentException("Unknown switch");
        }
        var value = (byte[])Packet.Clone();
        Packet[0] = 0;
        return value;
    }
}
