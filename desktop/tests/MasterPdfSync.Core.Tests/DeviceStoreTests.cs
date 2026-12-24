using System.Text;
using MasterPdfSync.Core;

namespace MasterPdfSync.Core.Tests;

public sealed class DeviceStoreTests : IDisposable
{
    private readonly TempState _temp = new();

    public void Dispose() => _temp.Dispose();

    private DeviceStore NewStore() => new(_temp.Paths);

    [Fact] public void Token_StoredOnlyAsHash() { var store = NewStore(); var (_, token) = store.Add("p"); Assert.DoesNotContain(token, store.ReadRawJson()); Assert.NotNull(store.FindByToken(token)); Assert.Null(store.FindByToken("wrong")); }
    [Fact] public void Remove_RevokesToken() { var store = NewStore(); var (d, t) = store.Add("p"); store.Remove(d.DeviceId); Assert.Null(store.FindByToken(t)); }

    [Fact]
    public void Add_PersistsAcrossInstances()
    {
        var (device, token) = NewStore().Add("هاتف");
        var reloaded = NewStore();
        Assert.Equal(device, Assert.Single(reloaded.All()));
        Assert.Equal(device, reloaded.FindByToken(token));
    }

    [Fact]
    public void File_IsNotPlainText()
    {
        NewStore().Add("visible-name");
        var bytes = File.ReadAllBytes(Path.Combine(_temp.Paths.StateDir, "devices.json"));
        Assert.DoesNotContain("visible-name", Encoding.UTF8.GetString(bytes));
    }

    [Fact]
    public void Touch_SetsLastSeenAndPersists()
    {
        var store = NewStore();
        var (device, _) = store.Add("p");
        Assert.Null(device.LastSeen);
        store.Touch(device.DeviceId);
        Assert.NotNull(Assert.Single(NewStore().All()).LastSeen);
    }

    [Fact]
    public void Changed_RaisedOnlyWhenSomethingChanges()
    {
        var store = NewStore();
        var count = 0;
        store.Changed += () => count++;
        var (device, _) = store.Add("p");
        store.Touch(device.DeviceId);
        Assert.True(store.Remove(device.DeviceId));
        Assert.False(store.Remove(device.DeviceId));
        store.Touch(device.DeviceId);
        Assert.Equal(3, count);
    }
}
