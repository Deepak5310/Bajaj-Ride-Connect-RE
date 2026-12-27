using System;
using System.Diagnostics;
using System.Threading;
using System.Threading.Tasks;

internal abstract class Controller : IDisposable
{
    readonly SemaphoreSlim sender = new SemaphoreSlim(1);
    readonly Stopwatch heartbeat = new Stopwatch();
    protected volatile bool stopped;
    protected int session;
    public readonly object Gate = new object();
    public Bike Bike = new Bike();
    public string State = "Starting";
    public string LastEvent = "Waiting for the phone";
    public int Sent;
    public bool Ready { get { return !stopped && Bike.HasStatus && heartbeat.IsRunning && heartbeat.ElapsedMilliseconds < 10000; } }

    public abstract Task Start();
    protected abstract Task<bool> Transmit(string button);
    protected virtual void OnFailure(Exception error) { LastEvent = error.Message; }
    protected void MarkStatus() { heartbeat.Restart(); }
    public virtual void Dispose() { stopped = true; }

    // A queued press belongs to the connection that was active when it was made.
    public async Task Send(string button)
    {
        int target;
        lock (Gate)
        {
            if (!Ready) return;
            target = session;
        }
        await sender.WaitAsync();
        try
        {
            Task<bool> transmission;
            lock (Gate)
            {
                if (!Ready || target != session) return;
                transmission = Transmit(button);
            }
            if (!await transmission) return;
            lock (Gate)
            {
                if (stopped || target != session) return;
                Sent++;
                LastEvent = button + " sent";
            }
        }
        catch (Exception e) { lock (Gate) if (!stopped && target == session) OnFailure(e); }
        finally { sender.Release(); }
    }
}
