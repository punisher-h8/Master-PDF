using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;
using Timer = System.Windows.Forms.Timer;

namespace MasterPdfSync.App;

/// <summary>
/// Hears when Windows wants to remove the drive a folder is on ("Safely remove"), and has the folder released
/// for it. Without that, watching the folder would keep Windows from removing the drive.
/// </summary>
internal sealed class DriveWatch : NativeWindow, IDisposable
{
    private const int DeviceChange = 0x0219;
    private const int QueryRemove = 0x8001, QueryRemoveFailed = 0x8002, RemoveComplete = 0x8004;
    private const int HandleReport = 6;
    private static readonly nint MessageOnly = -3;

    private readonly Action _release;
    private readonly Action _takeBack;
    private readonly Action _removed;
    // Should Windows never say how the removal ended.
    private readonly Timer _noAnswer = new() { Interval = 30_000 };
    private SafeFileHandle? _held; // Windows reports on the drive this is on.
    private string? _folder;

    /// <param name="release">Lets go of everything in the folder before it returns.</param>
    /// <param name="takeBack">Called if the drive stays after all.</param>
    /// <param name="removed">Called when the drive was removed.</param>
    public DriveWatch(Action release, Action takeBack, Action removed)
    {
        _release = release;
        _takeBack = takeBack;
        _removed = removed;
        _noAnswer.Tick += (_, _) => StaysAfterAll();
        CreateHandle(new CreateParams { Parent = MessageOnly });
    }

    internal nint Registration { get; private set; }

    internal bool IsHolding => _held is not null;

    /// <summary>Watches the drive of this folder, or none.</summary>
    public void Watch(string? folder)
    {
        if (folder == _folder) return;
        End();
        _folder = folder;
        if (folder is not null) Begin(folder);
    }

    public void Dispose()
    {
        End();
        _noAnswer.Dispose();
        DestroyHandle();
    }

    protected override void WndProc(ref Message m)
    {
        if (m.Msg == DeviceChange && m.LParam != 0 && Registration != 0
            && Marshal.PtrToStructure<Report>(m.LParam) is { Type: HandleReport } report
            && report.Registration == Registration)
        {
            switch ((int)m.WParam)
            {
                case QueryRemove:
                    _release();
                    // The registration stays, to hear how it ends.
                    _held?.Dispose();
                    _held = null;
                    _noAnswer.Start();
                    break;
                case QueryRemoveFailed:
                    StaysAfterAll();
                    break;
                case RemoveComplete:
                    End();
                    _removed();
                    break;
            }
            m.Result = 1; // Agreed.
            return;
        }
        base.WndProc(ref m);
    }

    private void StaysAfterAll()
    {
        var folder = _folder;
        End();
        if (folder is null || !Directory.Exists(folder))
        {
            _removed();
            return;
        }
        _folder = folder;
        Begin(folder);
        _takeBack();
    }

    // If this fails, only "Safely remove" suffers.
    private void Begin(string folder)
    {
        var handle = CreateFileW(folder, 1 /* list */, 7 /* any sharing */, 0, 3 /* existing */, 0x02000000 /* folders too */, 0);
        if (handle.IsInvalid)
        {
            handle.Dispose();
            return;
        }
        _held = handle;
        var filter = new Report
        {
            Size = Marshal.SizeOf<Report>(), Type = HandleReport, Handle = handle.DangerousGetHandle(),
        };
        Registration = RegisterDeviceNotificationW(Handle, ref filter, 0);
        if (Registration != 0) return;
        _held.Dispose();
        _held = null;
    }

    private void End()
    {
        _noAnswer.Stop();
        if (Registration != 0) UnregisterDeviceNotification(Registration);
        Registration = 0;
        _held?.Dispose();
        _held = null;
        _folder = null;
    }

    // DEV_BROADCAST_HANDLE
    [StructLayout(LayoutKind.Sequential)]
    private struct Report
    {
        public int Size;
        public int Type;
        public int Reserved;
        public nint Handle;
        public nint Registration;
        public Guid Event;
        public int NameOffset;
        public byte Data;
    }

    [DllImport("user32.dll")]
    private static extern nint RegisterDeviceNotificationW(nint window, ref Report filter, int flags);

    [DllImport("user32.dll")]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool UnregisterDeviceNotification(nint registration);

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)]
    private static extern SafeFileHandle CreateFileW(string name, int access, int share, nint security, int creation,
        int flags, nint template);
}
