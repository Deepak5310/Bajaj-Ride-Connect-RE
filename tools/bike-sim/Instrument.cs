using System;
using System.Globalization;
using System.Windows;
using System.Windows.Media;

// The fixed dial is a parked-bike illustration. Only the clock, link and music LCD use live data.
internal sealed class Instrument : FrameworkElement
{
    static readonly Brush White = Ink("#F0F2FF"), Blue = Ink("#405FFF"), Green = Ink("#4EE56F");
    static readonly Brush Amber = Ink("#FF942F"), Lcd = Ink("#F0FAFF"), Faint = Ink("#313949");
    static readonly Typeface Dial = new Typeface(new FontFamily("Arial"), FontStyles.Italic, FontWeights.Bold, FontStretches.Normal);
    static readonly Typeface Panel = new Typeface("Consolas");
    readonly DrawingGroup face = new DrawingGroup();
    readonly DrawingGroup clock = new DrawingGroup();
    string lastTime, title, elapsed, active, volume;
    StringInfo marquee;
    int charge = -1, offset, titleLength;
    bool connected, hasMedia, playing;
    DateTime nextScroll, flashUntil;
    public bool Menu { get; private set; }
    public bool PhonePage { get; private set; }

    public Instrument()
    {
        using (var d = face.Open()) DrawFace(d);
        face.Freeze();
    }

    static SolidColorBrush Ink(string hex)
    {
        var brush = new SolidColorBrush((Color)ColorConverter.ConvertFromString(hex));
        brush.Freeze();
        return brush;
    }

    static void Shape(DrawingContext d, string path, Brush color, double stroke = 0)
    {
        var pen = stroke == 0 ? null : new Pen(color, stroke) { LineJoin = PenLineJoin.Round };
        d.DrawGeometry(stroke == 0 ? color : null, pen, Geometry.Parse(path));
    }

    static void Label(DrawingContext d, string text, double x, double y, double size, Brush ink = null, Typeface font = null)
    {
        var label = new FormattedText(text, CultureInfo.InvariantCulture, FlowDirection.LeftToRight,
            font ?? Dial, size, ink ?? White, 1.0);
        d.DrawText(label, new Point(x, y));
    }

    static void Glow(DrawingContext d, int x, int y, int w, int h, Color tint)
    {
        var brush = new RadialGradientBrush(tint, Color.FromArgb(0, tint.R, tint.G, tint.B));
        d.DrawEllipse(brush, null, new Point(x, y), w, h);
    }

    static void Digits(DrawingContext d, string text, int x, int y, double scale)
    {
        int[] masks = { 63, 6, 91, 79, 102, 109, 125, 7, 127, 111 };
        string[] paths = {
            "M1 1 L3 0 H14 L16 1 L14 3 H3 Z", "M16 2 L17 4 V14 L15.5 16 L14 14 V4 Z",
            "M15.5 17 L17 19 V29 L16 31 L14 29 V19 Z", "M1 32 L3 30 H14 L16 32 L14 33 H3 Z",
            "M1.5 17 L3 19 V29 L1 31 L0 29 V19 Z", "M1 2 L3 4 V14 L1.5 16 L0 14 V4 Z",
            "M1.5 16.5 L3.5 15 H13.5 L15.5 16.5 L13.5 18 H3.5 Z"
        };
        d.PushTransform(new TranslateTransform(x,y));
        d.PushTransform(new ScaleTransform(scale,scale));
        d.PushTransform(new SkewTransform(-9,0));
        double left = 0;
        foreach (char digit in text)
        {
            if (digit == ':') {
                d.DrawRectangle(White, null, new Rect(left,9,3,3));
                d.DrawRectangle(White, null, new Rect(left,22,3,3));
                left += 7;
                continue;
            }
            d.PushTransform(new TranslateTransform(left,0));
            for (int i = 0; i < 7; i++)
                if ((masks[digit-'0'] & (1 << i)) != 0) Shape(d, paths[i], White);
            d.Pop();
            left += 21;
        }
        d.Pop(); d.Pop(); d.Pop();
    }

    static void DrawFace(DrawingContext d)
    {
        const string shell = "M16 108 Q18 78 48 65 L150 20 Q162 15 186 15 H695 Q729 15 748 31 L816 83 Q835 96 835 128 L826 316 Q825 341 796 350 L647 396 Q623 403 590 403 H217 Q199 403 176 394 L50 348 Q23 338 21 307 Z";
        var rim = new LinearGradientBrush(Color.FromRgb(96,103,116), Color.FromRgb(15,17,22), 89);
        rim.GradientStops.Add(new GradientStop(Color.FromRgb(37,42,50), .21));
        rim.GradientStops.Add(new GradientStop(Color.FromRgb(8,9,13), .77));
        d.PushTransform(new TranslateTransform(0,6));
        Shape(d,shell,Brushes.Black);
        d.Pop();
        Shape(d,shell,rim);
        Shape(d,shell,Ink("#090A0C"),2);
        d.PushTransform(new ScaleTransform(.979,.954,424,210));
        Shape(d,shell,Ink("#0C0F16"));
        Shape(d,shell,Ink("#484D56"),1);
        d.Pop();
        d.PushTransform(new ScaleTransform(.957,.912,424,210));
        Shape(d,shell,new LinearGradientBrush(Color.FromRgb(12,14,24),Color.FromRgb(2,3,8),65));
        Shape(d,shell,Brushes.Black,3);
        d.Pop();
        Glow(d,685,232,188,175,Color.FromArgb(65,52,46,216));

        Glow(d,141,82,43,30,Color.FromArgb(75,9,255,97));
        Shape(d,"M133 75 Q147 82 133 89 Z M149 75 Q135 82 149 89 Z M124 73 L130 76 M123 82 H130 M124 91 L130 88 M152 76 L158 73 M152 82 H159 M152 88 L158 91",Green,2.8);
        foreach (int x in new[] {461,558,720}) Glow(d,x,80,36,29,Color.FromArgb(70,255,94,8));
        d.DrawEllipse(null,new Pen(Amber,2.2),new Point(461,80),14,14);
        Shape(d,"M449 66 Q435 80 449 94 M473 66 Q487 80 473 94",Amber,2.6);
        Label(d,"ABS",450,74,10,Amber);
        Shape(d,"M544 73 H550 L554 70 H564 L568 75 H573 V72 H576 V87 H573 V84 H569 L566 90 H551 L547 86 H544 Z M541 71 V86 M554 66 H564 M559 66 V70",Amber,2.3);
        Shape(d,"M711 67 Q702 79 710 90 H730 Q738 79 729 67 M712 93 H728",Amber,2.5);
        Label(d,"TC",712,73,12,Amber);

        // Tachometer and the three split chrome dividers.
        var tach = new Pen(White,4.2);
        Label(d,"0",81,188,15); Label(d,"1",81,165,15); Label(d,"2",105,141,15);
        Shape(d,"M86 183 V187 M96 163 L104 155 M118 140 L130 134",White,4);
        for (int n=3; n<=12; n++)
        {
            int x=140+(n-3)*44;
            Label(d,n.ToString(),x-(n>9?8:4),120,16);
            if (n<12) d.DrawLine(tach,new Point(x+(n>=10?15:10),130),new Point(x+(n>=9?31:34),130));
        }
        Label(d,"x1000 rpm",43,206,11);
        Shape(d,"M121 186 H182 L202 191 H287 V193 H121 Z M297 191 H376 V193 H297 Z M388 191 H460 L476 185 H515 V193 H388 Z",White);
        Shape(d,"M126 290 H285 V292 H186 L164 297 H126 Z M297 290 H376 V292 H297 Z M388 290 H516 V292 H388 Z",White);
        Shape(d,"M143 348 H294 V350 H160 Z M305 348 H378 V350 H305 Z M388 348 H507 L521 343 H561 V350 H388 Z",White);

        Label(d,"TIME",183,158,15);
        Shape(d,"M128 227 V219 Q128 210 136 210 H145 M151 210 H160 Q168 210 168 219 V227 M128 232 V247 M168 232 V247 M128 252 V257 Q128 265 136 265 H145 M151 265 H160 Q168 265 168 257 V252",White,2.8);
        Label(d,"GEAR",128,270,13);
        Shape(d,"M245 239 L256 233 H301 L307 239 L296 245 H252 Z M351 239 L362 233 H407 L413 239 L402 245 H358 Z",White);
        Label(d,"Km/h",448,258,19);
        Label(d,"F",83,222,13);
        Shape(d,"M80 233 L68 242 Q65 244 66 251 L68 301 Q68 307 74 310 L108 324",White,2);
        Shape(d,"M80 270 V252 H92 V270 M78 270 H94 M81 260 H91 M92 262 H95 V267 Q101 273 101 264 V256 L96 251",White,1.8);
        Label(d,"FUEL",74,273,11); Label(d,"E",111,314,13);
        Shape(d,"M39 273 H62 V281 H39 Z M40 285 H62 L63 293 H40 Z",Green);
        Shape(d,"M42 298 H63 L65 306 H45 Z M50 311 H70 L86 319 H66 Z",Ink("#FF413F"));
        Label(d,"ODO",227,296,13);
        Digits(d,"8528",189,312,.87);
        Label(d,"km",264,320,16);
        Shape(d,"M322 304 H377 M464 304 H514",White,1);
        Label(d,"RIDE MODES",382,297,12);
        Label(d,"ROAD",321,320,13); Label(d,"SPORT",371,320,13);
        Label(d,"RAIN",432,320,13); Label(d,"OFFROAD",478,320,13);
        Shape(d,"M428 325 V318 H466 V325 M428 330 V338 H466 V330",White,1.4);
        for (int i=0; i<4; i++) d.DrawRoundedRectangle(Blue,null,new Rect(535+i*5,305-i*4,4,6+i*4),1,1);

        var lcd = new LinearGradientBrush(Color.FromRgb(124,167,255),Color.FromRgb(70,78,214),58);
        lcd.GradientStops.Add(new GradientStop(Color.FromRgb(87,120,243),.43));
        d.DrawRectangle(Ink("#101336"),new Pen(Ink("#232455"),2),new Rect(586,120,212,211));
        d.DrawRectangle(lcd,new Pen(Ink("#829EFF"),1),new Rect(590,124,204,203));
        var scanLine = Ink("#0B17285B");
        for (int y=125; y<327; y+=3) d.DrawRectangle(scanLine,null,new Rect(590,y,204,1));
        d.DrawRectangle(Lcd,null,new Rect(592,157,200,1.7));
    }

    public void Flash(string name)
    {
        active = name;
        flashUntil = DateTime.UtcNow.AddMilliseconds(330);
        InvalidateVisual();
    }

    public bool Navigate(string button)
    {
        if (button == "Back")
        {
            Menu = !Menu;
            PhonePage = false;
        }
        else if (Menu)
        {
            if (button == "Set") Menu = false;
            else PhonePage = !PhonePage;
        }
        else if (PhonePage)
        {
            if (button == "Set") PhonePage = false;
        }
        else return false;
        InvalidateVisual();
        return true;
    }

    public void Update(Bike bike)
    {
        var now = DateTime.Now;
        string time = now.ToString("h:mm tt",CultureInfo.InvariantCulture);
        bool dirty = time != lastTime;
        if (dirty)
        {
            using (var d = clock.Open())
            {
                Digits(d,time.Split(' ')[0],time.Length == 7 ? 257 : 241,150,.84);
                Label(d,time.Substring(time.Length-2),320,159,14);
            }
            lastTime = time;
        }
        string song = bike == null ? "NO LINK" : String.IsNullOrWhiteSpace(bike.Title) ? "NO TRACK" : bike.Title.ToUpperInvariant();
        string pos = bike == null || !bike.HasMedia ? "--:--" : String.Format("{0:00}:{1:00}",bike.Position/60,bike.Position%60);
        string level = bike == null || bike.Volume < 0 ? "--" : bike.Volume + "/" + bike.MaxVolume;
        int bars = bike == null ? -1 : bike.Battery;
        bool play = bike != null && bike.Playing;
        if (song != title)
        {
            title = song;
            titleLength = new StringInfo(song).LengthInTextElements;
            marquee = titleLength > 12 ? new StringInfo(song + "   " + song) : null;
            offset = 0;
            nextScroll = now.AddSeconds(1.5);
            dirty = true;
        }
        if (marquee != null && now >= nextScroll)
        {
            offset = (offset + 1) % (titleLength + 3);
            nextScroll = now.AddMilliseconds(offset == 0 ? 1500 : 300);
            dirty = true;
        }
        if (active != null && DateTime.UtcNow >= flashUntil) { active = null; dirty = true; }
        dirty |= connected != (bike != null) || pos != elapsed || level != volume || bars != charge || playing != play;
        elapsed = pos; volume = level; charge = bars; playing = play; connected = bike != null;
        hasMedia = connected && bike.HasMedia;
        if (dirty) InvalidateVisual();
    }

    protected override void OnRender(DrawingContext d)
    {
        d.DrawDrawing(face);
        d.DrawDrawing(clock);
        var link = connected ? Blue : Faint;
        Shape(d,"M529 155 L541 168 L534 175 V148 L541 154 L529 168",link,3.2);
        var battery = connected ? Green : Faint;
        d.DrawRoundedRectangle(null,new Pen(battery,1.7),new Rect(534,258,23,13),2,2);
        d.DrawRectangle(battery,null,new Rect(558,261,2,7));
        for (int i=0; i<charge; i++) d.DrawRectangle(Green,null,new Rect(536+i*5,260,4,9));

        d.PushTransform(new TranslateTransform(590,124));
        if (Menu || PhonePage) Label(d,Menu ? "Menu" : "Phone",6,2,25,Lcd,Panel);
        else MatrixText(d,"Music",6,7,3);
        if (Menu)
        {
            for (int i=0; i<2; i++)
            {
                bool selected = (i==1)==PhonePage;
                if (selected) d.DrawRectangle(Lcd,null,new Rect(6,46+i*42,191,36));
                Label(d,i==0 ? "Music" : "Phone",14,50+i*42,21,selected ? Blue : Lcd,Panel);
            }
            Label(d,"SET  Select",9,161,17,Lcd,Panel);
        }
        else if (PhonePage)
        {
            Label(d,connected ? "CONNECTED" : "NO LINK",7,45,21,Lcd,Panel);
            Label(d,"Volume " + volume,7,91,18,Lcd,Panel);
            Label(d,"Battery " + (charge<0 ? "--" : charge + "/4"),7,124,18,Lcd,Panel);
            Label(d,"SET  Music",7,166,16,Lcd,Panel);
        }
        else
        {
            d.PushClip(new RectangleGeometry(new Rect(5,38,195,41)));
            string line = marquee == null ? title : marquee.SubstringByTextElements(offset,12);
            MatrixText(d,line,6,46,2.65);
            d.Pop();
            MatrixText(d,elapsed,10,100,elapsed.Length > 5 ? 2.05 : 2.6);
            Label(d,!connected ? "OFF" : !hasMedia ? "IDLE" : playing ? "PLAY" : "PAUSE",11,130,14,Lcd,Panel);
            Label(d,"VOL " + volume,11,170,14,Lcd,Panel);
            d.PushTransform(new TranslateTransform(102,92));
            Pad(d,"Up","M9 5 L16 0 H80 L87 5 L50 40 H46 Z");
            Pad(d,"Back","M5 10 L41 45 V52 L5 87 L1 82 V15 Z");
            Pad(d,"Set","M91 10 L96 15 V82 L91 87 L55 52 V45 Z");
            Pad(d,"Down","M9 92 L46 57 H50 L87 92 L81 97 H15 Z");
            Shape(d,"M44 6 L50 11 L44 16 Z M52 6 H54 V16 H52 Z M53 81 L47 86 L53 91 Z M43 81 H45 V91 H43 Z M74 42 L80 48 L74 54 Z M81 42 H83 V54 H81 Z M85 42 H87 V54 H85 Z",Lcd);
            Shape(d,"M43 23 H46 L50 19 V31 L46 27 H43 Z M43 70 H46 L50 66 V78 L46 74 H43 Z",Lcd);
            Shape(d,"M53 21 Q57 25 53 29 M56 19 Q62 25 56 31 M53 71 H58 M9 47 L14 43 M9 47 L14 51 M10 47 H22 Q31 47 28 53 Q26 57 16 56",Lcd,1.4);
            d.Pop();
        }
        d.Pop();
    }

    void Pad(DrawingContext d, string name, string path)
    {
        if (name == active) Shape(d,path,Ink("#7148DFFF"));
        Shape(d,path,Ink("#C7E8F5FF"),1.3);
    }

    // Each byte is a vertical column of the five-by-seven music display.
    const string Glyphs = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZusic:-. /";
    static readonly byte[] Columns = {
        62,65,65,65,62, 0,66,127,64,0, 98,81,73,73,70, 34,65,73,73,54, 24,20,18,127,16,
        39,69,69,69,57, 62,73,73,73,50, 1,1,113,9,7, 54,73,73,73,54, 38,73,73,73,62,
        126,9,9,9,126, 127,73,73,73,54, 62,65,65,65,34, 127,65,65,65,62, 127,73,73,73,65,
        127,9,9,9,1, 62,65,73,73,58, 127,8,8,8,127, 0,65,127,65,0, 32,64,64,64,63,
        127,8,20,34,65, 127,64,64,64,64, 127,2,12,2,127, 127,4,8,16,127, 62,65,65,65,62,
        127,9,9,9,6, 62,65,81,33,94, 127,9,25,41,70, 38,73,73,73,50, 1,1,127,1,1,
        63,64,64,64,63, 31,32,64,32,31, 127,32,24,32,127, 99,20,8,20,99, 7,8,112,8,7,
        97,81,73,69,67, 60,64,64,64,124, 72,84,84,84,36, 0,68,125,64,0, 56,68,68,68,68,
        0,0,36,0,0, 8,8,8,8,8, 0,0,64,0,0, 0,0,0,0,0, 96,16,8,4,3
    };

    static void MatrixText(DrawingContext d, string text, double x, double y, double pitch)
    {
        foreach (char ch in text)
        {
            if (Glyphs.IndexOf(ch) >= 0) continue;
            Label(d,text,x,y-5,9.7*pitch,Lcd,Panel);
            return;
        }
        foreach (char ch in text)
        {
            int start = Glyphs.IndexOf(ch)*5;
            for (int col=0; col<5; col++)
                for (int row=0; row<7; row++)
                    if ((Columns[start+col] & (1<<row)) != 0)
                        d.DrawRectangle(Lcd,null,new Rect(x+col*pitch,y+row*pitch,pitch-.06,pitch-.06));
            x += 6*pitch;
        }
    }
}
