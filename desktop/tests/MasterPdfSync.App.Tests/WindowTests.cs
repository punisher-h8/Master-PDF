using System.Drawing;
using System.Windows.Forms;
using MasterPdfSync.Core;

namespace MasterPdfSync.App.Tests;

/// <summary>
/// Lays out the real window in both languages and at 100 % and 200 % and looks for text that does not fit.
/// With MPS_RENDER_DIR set, a picture of each is saved there as pc-*.png.
/// </summary>
public sealed class WindowTests
{
    private const string Folder = @"C:\Users\Somebody\Documents\Master PDF";

    public static TheoryData<string, bool, int> States()
    {
        var data = new TheoryData<string, bool, int>();
        foreach (var state in new[] { "not-linked", "linked", "busy", "address-changed", "folder-missing", "wrong-drive", "link-another", "empty" })
            foreach (var arabic in new[] { true, false })
                foreach (var percent in new[] { 100, 200 })
                    data.Add(state, arabic, percent);
        return data;
    }

    private static WindowModel Model(string state)
    {
        var now = new DateTimeOffset(new DateTime(2026, 12, 25, 11, 13, 0, DateTimeKind.Local));
        var phone = new PairedDevice("a", "Xiaomi 13T Pro", new string('0', 64), now, now);
        var tablet = new PairedDevice("b", UiText.Arabic ? "جهاز غرفة المعيشة اللوحي" : "Living room tablet", new string('0', 64), now, null);
        RecentItem Item(string name, bool arrived, int minutes, bool there = true, string from = "Xiaomi 13T Pro") =>
            new(name, arrived, from, now.AddMinutes(-minutes), there ? Path.Combine(Folder, name) : null);
        var linked = new WindowModel
        {
            Status = string.Format(UiText.LastSync, UiText.DateAndTime(now), UiText.InText(phone.Name)),
            Devices = [phone], Folder = Folder, Addresses = ["192.168.100.3:53317"], Autostart = true,
            Recent =
            [
                Item("عقد الإيجار 2026.pdf", true, 0), Item("Invoice 10482.pdf", false, 12),
                Item("محاضر الاجتماع السنوي لمجلس إدارة الشركة مع الملاحق والجداول التفصيلية (2).pdf", true, 64),
                Item("scan_20261224.jpg", true, 700), Item("Old report.pdf", true, 1500, there: false),
                Item("خطة المشروع.pdf", false, 1600, from: tablet.Name), Item("Boarding pass.pdf", true, 2900),
                Item("Manual v3.pdf", false, 4000),
            ],
        };
        var payload = new QrPayload(1, "TEST-PC", ["192.168.100.3"], 53317, new string('a', 64), "bm90IGEgcmVhbCBjb2Rl").ToJson();
        var qr = new QrModel(payload, now.AddMinutes(10), null);
        return state switch
        {
            "not-linked" => linked with { Status = UiText.Waiting, Devices = [], Recent = [], Qr = qr },
            "busy" => linked with { Busy = new BusyModel(UiText.Copying, 0.45) },
            "address-changed" => linked with
            {
                AddressChanged = true, Addresses = ["192.168.100.7:53317", "10.0.0.15:53317"], Devices = [phone, tablet],
                Added = UiText.Imported(new ImportResult(["a.pdf", "b.pdf"], [new SkippedFile("photo.heic", SkipReason.NotPdf)])),
            },
            "folder-missing" => linked with
            {
                Status = UiText.FolderMissingStatus, Folder = @"E:\Master PDF", Error = UiText.FolderMissing(@"E:\Master PDF"),
                CanAdd = false, FolderMissing = true, Addresses = [], Recent = linked.Recent.Select(r => r with { FullPath = null }).ToList(),
            },
            "wrong-drive" => Model("folder-missing") with { Error = UiText.OtherFolder(@"E:\Master PDF"), OtherFolderPdfs = 3 },
            "link-another" => linked with { Qr = qr },
            "empty" => linked with { Recent = [], Folder = @"\\server\shared documents\a rather long folder name\and another one\Master PDF" },
            _ => linked,
        };
    }

    // The controls want a thread like the program's own.
    private static void OnUiThread(Action action)
    {
        Exception? error = null;
        var thread = new Thread(() =>
        {
            try
            {
                action();
            }
            catch (Exception e)
            {
                error = e;
            }
        });
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        thread.Join();
        if (error is not null) throw new Xunit.Sdk.XunitException(error.ToString());
    }

    private static MainForm Open(WindowModel model, Size? size = null)
    {
        Application.SetColorMode(SystemColorMode.Dark);
        // Off the screen and without taking the focus.
        var form = new MainForm(size) { Quiet = true, ShowInTaskbar = false };
        form.StartPosition = FormStartPosition.Manual;
        form.Location = new Point(-20000, -20000);
        form.Display(model);
        form.Show();
        Application.DoEvents();
        return form;
    }

    internal static void In(bool arabic, int percent, Action action) => OnUiThread(() =>
    {
        UiText.Arabic = arabic;
        Theme.Scale = percent / 100F;
        action();
    });

    [Theory]
    [MemberData(nameof(States))]
    public void EverythingFits(string state, bool arabic, int percent) => In(arabic, percent, () =>
    {
        using var form = Open(Model(state));
        if (state == "link-another") form.Linking = true;
        Application.DoEvents();
        Save(form, $"pc-{state}-{(arabic ? "ar" : "en")}-{percent}.png");

        AssertFits(form);
    });

    [Theory]
    [InlineData(true, 420, 420)]
    [InlineData(false, 420, 420)]
    [InlineData(true, 900, 1000)]
    [InlineData(false, 900, 1000)]
    public void EverythingFits_InOtherSizes(bool arabic, int width, int height)
    {
        foreach (var state in new[] { "not-linked", "address-changed", "empty" })
            In(arabic, 100, () =>
            {
                using var form = Open(Model(state), new Size(width, height));
                Save(form, $"pc-{state}-{(arabic ? "ar" : "en")}-100-{width}x{height}.png");

                AssertFits(form);
            });
    }

    [Fact]
    public void LinkedWindow_ShowsFilesFirst_AndTheCodeOnRequest() => In(arabic: false, 100, () =>
    {
        using var form = Open(Model("linked"));
        Assert.False(form.WantsQr);
        Assert.True(Find<RecentList>(form).Visible);
        Assert.False(Find<QrPanel>(form).Visible);

        form.Linking = true;
        Assert.True(form.WantsQr && Find<QrPanel>(form).Visible);
        Assert.False(Find<RecentList>(form).Visible);

        form.Display(Model("not-linked")); // The last phone was unlinked meanwhile.
        form.Display(Model("linked"));
        Assert.False(form.WantsQr);
    });

    [Fact]
    public void List_KeepsTheSelection_WhenAFileArrives() => In(arabic: false, 100, () =>
    {
        var model = Model("linked");
        using var form = Open(model);
        var list = Find<RecentList>(form);
        list.SelectedIndex = 2;

        form.Display(model with { Recent = [new RecentItem("new.pdf", true, "X", DateTimeOffset.Now, @"C:\new.pdf"), .. model.Recent] });

        Assert.Equal(3, list.SelectedIndex);
    });

    [Fact]
    public void FocusingTheList_SelectsTheFirstFile() => In(arabic: true, 100, () =>
    {
        using var form = Open(Model("linked"));
        var list = Find<RecentList>(form);
        Assert.Equal(-1, list.SelectedIndex);

        Tell(list, "OnGotFocus");
        Assert.Equal(0, list.SelectedIndex);

        list.SelectedIndex = 2;
        Tell(list, "OnGotFocus");
        Assert.Equal(2, list.SelectedIndex);
    });

    // As Windows does. The test must not take the user's focus for it.
    private static void Tell(Control control, string method) => control.GetType()
        .GetMethod(method, System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.NonPublic)!
        .Invoke(control, [EventArgs.Empty]);

    [Fact]
    public void ChosenSize_IsUsed() => In(arabic: true, 100, () =>
    {
        // Small enough for every screen: Windows itself limits a window to the screen it is on, and CI
        // machines have small ones.
        using var form = Open(Model("linked"), new Size(640, 520));

        Assert.Equal(new Size(640, 520), form.ClientSize);
    });

    internal static T Find<T>(Control root) where T : Control => All(root).OfType<T>().Single();

    internal static IEnumerable<Control> All(Control root) =>
        root.Controls.Cast<Control>().SelectMany(c => All(c).Prepend(c));

    // Every visible text has the room it needs, and nothing sticks out of what it is in.
    private static void AssertFits(MainForm form)
    {
        foreach (var control in All(form).Where(c => c.Visible))
        {
            var name = $"{control.GetType().Name} \"{control.Text}\"";
            if (control.Parent is { } parent && control != form.Content && parent != form && control.Dock != DockStyle.Fill)
                Assert.True(parent.ClientRectangle.Contains(control.Bounds), $"{name} {control.Bounds} in {parent.GetType().Name} {parent.ClientRectangle}");
            if (control is not (Label or Button or CheckBox) || control.Text.Length == 0) continue;
            var needed = control.GetPreferredSize(new Size(control.Width, 0));
            Assert.True(needed.Width <= control.Width && needed.Height <= control.Height, $"{name} needs {needed} and has {control.Size}");
        }
        var visible = All(form.Content).Where(c => c.Visible && c.Parent == form.Content).ToList();
        foreach (var one in visible)
            foreach (var other in visible.Where(o => o != one))
                Assert.False(one.Bounds.IntersectsWith(other.Bounds), $"{one} overlaps {other}");
    }

    private static void Save(MainForm form, string name)
    {
        if (Environment.GetEnvironmentVariable("MPS_RENDER_DIR") is not { Length: > 0 } folder) return;
        var shown = form.Content.Parent!; // The window as it is, with its scroll bar if it has one.
        using var picture = new Bitmap(shown.Width, shown.Height);
        shown.DrawToBitmap(picture, new Rectangle(Point.Empty, shown.Size));
        picture.Save(Path.Combine(folder, name));
    }
}
