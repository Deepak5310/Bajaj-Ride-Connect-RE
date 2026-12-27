using System;
using System.IO;
using System.Reflection;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows.Shapes;
using System.Windows.Threading;

internal sealed class Dashboard
{
    readonly Window window;
    readonly DispatcherTimer hold = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(550) };
    readonly DispatcherTimer refresh = new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(150) };
    readonly Instrument meter = new Instrument();
    Controller link;
    string pressed, error;
    bool held;

    [STAThread]
    static int Main()
    {
        try
        {
            var app = new Application();
            var dashboard = new Dashboard();
            return app.Run(dashboard.window);
        }
        catch (Exception ex)
        {
            MessageBox.Show(ex.Message, "Bike simulator");
            return 1;
        }
    }

    T Find<T>(string name) where T : FrameworkElement { return (T)window.FindName(name); }
    void Text(string name, string value)
    {
        var label = Find<TextBlock>(name);
        if (label.Text == value) return;
        label.Text = value;
        label.ToolTip = value;
    }

    public Dashboard(Controller controller = null)
    {
        link = controller;
        using (Stream xaml = Assembly.GetExecutingAssembly().GetManifestResourceStream("Dashboard.xaml"))
            window = (Window)XamlReader.Load(xaml);
        window.Width = Math.Min(window.Width, SystemParameters.WorkArea.Width);
        window.Height = Math.Min(window.Height, SystemParameters.WorkArea.Height);
        Find<Grid>("Instrument").Children.Add(meter);
        Find<Button>("Power").Click += Power;
        Find<Button>("Usb").Click += Power;
        foreach (string name in new[] { "Up", "Down", "Back", "Set" })
        {
            var button = Find<Button>(name);
            if (name == "Up" || name == "Down")
            {
                button.PreviewMouseLeftButtonDown += (s, e) => Begin(name);
                button.PreviewMouseLeftButtonUp += (s, e) => End(name, button.IsMouseOver);
                button.LostMouseCapture += (s, e) => End(name, false);
            }
            else button.Click += (s, e) => Send(name);
        }
        window.PreviewKeyDown += (s, e) => {
            if (e.IsRepeat || Keyboard.Modifiers != ModifierKeys.None) return;
            switch (e.Key)
            {
                case Key.Up: case Key.Down: Begin(e.Key.ToString()); break;
                case Key.Space: Send("Set"); break;
                case Key.Escape: case Key.Back: Send("Back"); break;
                case Key.Left: Send("Previous"); break;
                case Key.Right: Send("Next"); break;
            }
        };
        window.PreviewKeyUp += (s, e) => End(e.Key.ToString(), true);
        window.Deactivated += (s, e) => End(pressed, false);
        window.Closed += (s, e) => { hold.Stop(); refresh.Stop(); if (link != null) link.Dispose(); };
        hold.Tick += (s, e) => Hold();
        refresh.Tick += (s, e) => Render();
        Render();
        window.Loaded += (s, e) => refresh.Start();
    }

    internal void Begin(string name)
    {
        if (pressed != null || (!meter.Menu && (link == null || !link.Ready))) return;
        pressed = name;
        held = false;
        hold.Start();
    }

    internal void Hold()
    {
        if (pressed == null || held) return;
        hold.Stop();
        held = true;
        Send(meter.Menu ? pressed : pressed == "Up" ? "Next" : "Previous");
    }

    internal void End(string name, bool activate)
    {
        if (pressed == null || name != pressed) return;
        hold.Stop();
        pressed = null;
        if (activate && !held) Send(name);
    }

    async void Send(string name)
    {
        if (name == "Set" || name == "Back") End(pressed, false);
        meter.Flash(name == "Next" ? "Up" : name == "Previous" ? "Down" : name);
        if (!meter.Navigate(name) && link != null) await link.Send(name);
        Render();
    }

    async void Power(object sender, RoutedEventArgs args)
    {
        var button = (Button)sender;
        bool usb = button.Name == "Usb";
        Find<Button>("Power").IsEnabled = Find<Button>("Usb").IsEnabled = false;
        error = null;
        try
        {
            if (link == null)
            {
                link = usb ? (Controller)new UsbController() : new Cluster();
                await link.Start();
            }
            else
            {
                End(pressed, false);
                link.Dispose();
                link = null;
            }
        }
        catch (Exception ex)
        {
            error = ex.Message;
            if (link != null) link.Dispose();
            link = null;
        }
        finally
        {
            Find<Button>("Power").IsEnabled = link == null || !usb;
            Find<Button>("Usb").IsEnabled = link == null || usb;
            Render();
        }
    }

    void Render()
    {
        lock (link == null ? this : link.Gate)
        {
            bool ready = link != null && link.Ready;
            if (!ready && !meter.Menu) End(pressed, false);
            bool usb = link is UsbController;
            var bike = ready ? link.Bike : null;
            meter.Update(bike);
            Find<Button>("Power").Content = link is Cluster ? "Stop BLE" : "Start BLE (experimental)";
            Find<Button>("Usb").Content = usb ? "Stop USB" : "Start USB";
            Text("Link", ready ? (usb ? "USB connected" : "BLE connected") : link == null ? "Offline" : "Waiting");
            Find<Ellipse>("Lamp").Fill = ready ? Brushes.SpringGreen : Brushes.SlateGray;
            Text("Action", meter.Menu ? "↑ ↓   Select item       SET   Open" : meter.PhonePage ? "SET   Music" : "← →   Previous / Next      •      Hold 0.55 s");
            Text("Title", !ready ? link == null ? "Choose a connection" : usb ? "Waiting for USB" : "Waiting for My Pulsar" :
                String.IsNullOrWhiteSpace(bike.Title) ? "No active track" : bike.Title);
            Text("Artist", ready ? bike.Artist : error ?? (link == null
                ? "USB controls Android directly. BLE connects to My Pulsar."
                : usb ? "Connect one phone and allow USB debugging." : "Unlock the phone and tap Connect bike in My Pulsar."));
            Text("Event", link == null ? "Local simulator" : ready ? link.Sent + " inputs    ·    " + link.LastEvent : link.State);
            Text("Receipt", ready ? bike.Receipt : link == null ? "Tap or hold the switches to send a command" : link.LastEvent);
        }
    }
}
