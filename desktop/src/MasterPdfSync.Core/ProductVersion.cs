namespace MasterPdfSync.Core;

/// <summary>The program's version, set in Directory.Build.props.</summary>
public static class ProductVersion
{
    public static string Current { get; } = typeof(ProductVersion).Assembly.GetName().Version!.ToString(3);
}
