using System.Collections.Concurrent;
using System.Security.Cryptography;
using System.Text;

namespace MasterPdfSync.Core.Tests;

/// <summary>Uploads, renames, deletions and listings at once. No phone content may ever be offered.</summary>
public sealed class StressTests : IDisposable
{
    private static readonly TimeSpan Budget = TimeSpan.FromSeconds(8);

    private readonly TempState _temp = new();

    public void Dispose() => _temp.Dispose();

    [Fact]
    public async Task PhoneContent_IsNeverOffered()
    {
        var folder = _temp.Paths.FilesDir;
        Directory.CreateDirectory(folder);
        var store = new FileStore(_temp.Paths, new FileRegistry(_temp.Paths), _ => true)
        {
            HashStep = () => Thread.Sleep(Random.Shared.Next(3)),
        };
        File.WriteAllText(Path.Combine(folder, "pc.pdf"), "mine");
        var offered = new ConcurrentBag<string>();
        var errors = new ConcurrentBag<Exception>();
        var end = DateTime.UtcNow + Budget;
        var uploads = 0;

        Task Repeat(Func<Task> work) => Task.Run(async () =>
        {
            while (DateTime.UtcNow < end)
            {
                try
                {
                    await work();
                }
                catch (Exception e) when (e is IOException or UnauthorizedAccessException)
                {
                    // The others were faster.
                }
                catch (Exception e)
                {
                    errors.Add(e);
                }
            }
        });
        async Task Upload(int phone)
        {
            var n = Interlocked.Increment(ref uploads);
            var data = Encoding.UTF8.GetBytes("phone " + n);
            await store.ReceiveAsync("phone-a", ItemKind.Pdf, $"k{n % 6}-{phone}", "d" + n % 6,
                Convert.ToHexStringLower(SHA256.HashData(data)), new MemoryStream(data), data.Length, CancellationToken.None);
        }
        void List()
        {
            foreach (var entry in store.ListPcFiles())
                if (entry.RelativePath != "pc.pdf") offered.Add(entry.RelativePath);
        }
        string? AnyPhoneFile(int atLeast = 1) => Directory.GetFiles(folder, "d*.pdf") is { } files && files.Length >= atLeast
            ? files[Random.Shared.Next(files.Length)] : null;

        await Task.WhenAll(
            Repeat(() => Upload(0)), Repeat(() => Upload(1)), Repeat(() => Upload(2)),
            Repeat(() => { List(); return Task.CompletedTask; }), Repeat(() => { List(); return Task.CompletedTask; }),
            Repeat(async () =>
            {
                if (AnyPhoneFile() is { } file) File.Move(file, Path.Combine(folder, $"d-r{Random.Shared.Next(1000)}.pdf"));
                await Task.Delay(10);
            }),
            Repeat(async () =>
            {
                if (AnyPhoneFile(9) is { } file) File.Delete(file);
                await Task.Delay(5);
            }));
        List();
        List();

        Assert.True(errors.IsEmpty, errors.FirstOrDefault()?.ToString());
        Assert.True(uploads > 20, $"Only {uploads} uploads.");
        Assert.True(offered.IsEmpty, $"offered {offered.Distinct().Count()} of {uploads}: {string.Join(", ", offered.Distinct().Take(5))}");
    }
}
