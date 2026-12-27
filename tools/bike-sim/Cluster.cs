using System;
using System.Linq;
using System.Runtime.CompilerServices;
using System.Threading.Tasks;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.GenericAttributeProfile;
using Windows.Foundation;
using Windows.Storage.Streams;

// Windows ships split WinMD files. Use them directly without a separate SDK install.
internal static class WinRT
{
    public static TaskAwaiter<T> GetAwaiter<T>(this IAsyncOperation<T> operation)
    {
        var source = new TaskCompletionSource<T>(TaskCreationOptions.RunContinuationsAsynchronously);
        operation.Completed = (op, status) => {
            try { source.SetResult(op.GetResults()); }
            catch (Exception e) { source.SetException(e); }
        };
        return source.Task.GetAwaiter();
    }

    public static IBuffer AsBuffer(this byte[] data)
    {
        using (var writer = new DataWriter()) { writer.WriteBytes(data); return writer.DetachBuffer(); }
    }

    public static byte[] ToArray(this IBuffer buffer)
    {
        var data = new byte[buffer.Length];
        using (var reader = DataReader.FromBuffer(buffer)) reader.ReadBytes(data);
        return data;
    }
}

internal sealed class Cluster : Controller
{
    GattServiceProvider service;
    GattLocalCharacteristic controls;
    string owner;

    public override async Task Start()
    {
        var adapter = await BluetoothAdapter.GetDefaultAsync();
        if (adapter == null || !adapter.IsPeripheralRoleSupported)
            throw new InvalidOperationException("This Bluetooth adapter cannot host a BLE peripheral.");
        var result = await GattServiceProvider.CreateAsync(Bike.Id(0));
        if (result.Error != BluetoothError.Success) throw new InvalidOperationException("Bluetooth: " + result.Error);
        service = result.ServiceProvider;
        foreach (int channel in new[] { 2, 6, 10 })
        {
            var options = new GattLocalCharacteristicParameters();
            options.CharacteristicProperties = channel == 10
                ? GattCharacteristicProperties.Read | GattCharacteristicProperties.Notify
                : GattCharacteristicProperties.Write | GattCharacteristicProperties.WriteWithoutResponse;
            var created = await service.Service.CreateCharacteristicAsync(Bike.Id(channel), options);
            if (created.Error != BluetoothError.Success) throw new InvalidOperationException("GATT: " + created.Error);
            if (channel == 10)
            {
                controls = created.Characteristic;
                controls.ReadRequested += Read;
            }
            else created.Characteristic.WriteRequested += Write;
        }
        if (stopped) return;
        service.AdvertisementStatusChanged += AdvertisementChanged;
        State = "Advertising";
        service.StartAdvertising(new GattServiceProviderAdvertisingParameters { IsDiscoverable = true, IsConnectable = true });
    }

    void AdvertisementChanged(GattServiceProvider sender, GattServiceProviderAdvertisementStatusChangedEventArgs args)
    {
        lock (Gate) State = args.Error == BluetoothError.Success ? args.Status.ToString() : args.Error.ToString();
    }

    async void Read(GattLocalCharacteristic sender, GattReadRequestedEventArgs args)
    {
        var deferral = args.GetDeferral();
        try
        {
            var request = await args.GetRequestAsync();
            if (request == null) return;
            lock (Gate)
            {
                var id = args.Session.DeviceId.Id;
                if (stopped || (Ready && owner != id)) { request.RespondWithProtocolError(0x0E); return; }
                if (request.Offset > Bike.Packet.Length) { request.RespondWithProtocolError(0x07); return; }
                if (request.Offset == 0 && !Ready)
                {
                    session++;
                    owner = id;
                    Bike = new Bike();
                    LastEvent = "Baseline read";
                }
                request.RespondWithValue(Bike.Packet.Skip((int)request.Offset).ToArray().AsBuffer());
            }
        }
        catch (Exception e) { lock (Gate) LastEvent = e.Message; }
        finally { deferral.Complete(); }
    }

    async void Write(GattLocalCharacteristic sender, GattWriteRequestedEventArgs args)
    {
        var deferral = args.GetDeferral();
        try
        {
            var request = await args.GetRequestAsync();
            if (request == null) return;
            lock (Gate)
            {
                bool reply = request.Option == GattWriteOption.WriteWithResponse;
                if (stopped || args.Session.DeviceId.Id != owner)
                {
                    if (reply) request.RespondWithProtocolError(0x0E);
                    return;
                }
                int channel = sender.Uuid == Bike.Id(2) ? 2 : 6;
                if (request.Offset != 0 || !Bike.Receive(channel, request.Value.ToArray()))
                {
                    if (reply) request.RespondWithProtocolError(0x0D);
                    return;
                }
                if (channel == 2) MarkStatus();
                if (reply) request.Respond();
            }
        }
        catch (Exception e) { lock (Gate) LastEvent = e.Message; }
        finally { deferral.Complete(); }
    }

    protected override async Task<bool> Transmit(string button)
    {
        int target = session;
        var phone = controls.SubscribedClients.FirstOrDefault(c => c.Session.DeviceId.Id == owner);
        if (phone == null) { LastEvent = "Waiting for the phone to subscribe"; return false; }
        var value = Bike.Press(button);
        if (value == null) { LastEvent = "Volume limit"; return false; }
        await Notify(phone, value);
        if (value[0] != 0)
        {
            // Zero is a release on the switch profile.
            await Task.Delay(90);
            lock (Gate) if (!Ready || session != target) return false;
            value[0] = 0;
            await Notify(phone, value);
        }
        return true;
    }

    async Task Notify(GattSubscribedClient phone, byte[] value)
    {
        var result = await controls.NotifyValueAsync(value.AsBuffer(), phone);
        if (result.Status != GattCommunicationStatus.Success) throw new InvalidOperationException(result.Status.ToString());
    }

    public override void Dispose()
    {
        base.Dispose();
        if (service == null) return;
        service.AdvertisementStatusChanged -= AdvertisementChanged;
        foreach (var characteristic in service.Service.Characteristics)
        {
            if (characteristic == controls) characteristic.ReadRequested -= Read;
            else characteristic.WriteRequested -= Write;
        }
        service.StopAdvertising();
    }
}
