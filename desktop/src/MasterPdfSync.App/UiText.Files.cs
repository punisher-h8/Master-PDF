using MasterPdfSync.Core;

namespace MasterPdfSync.App;

// About the files: the last transfers, adding PDFs, and the folder they are in.
internal static partial class UiText
{
    private const int MaxNames = 5; // Before "and 12 more".

    public static string Recent => T("آخر الملفات", "Recent files");
    public static string NoRecent => T("ستظهر هنا الملفات التي تصل من هاتفك والتي تُرسل إليه.",
        "Files that arrive from your phone, and those sent to it, will appear here.");
    public static string FromPhone => T("وصل من {0}", "Arrived from {0}");
    public static string ToPhone => T("أُرسل إلى {0}", "Sent to {0}");
    public static string Gone => T("لم يعد موجودًا", "No longer there");
    public static string GoneMessage => T("هذا الملف لم يعد موجودًا في المجلد:", "This file is no longer in the folder:");
    public static string Open => T("فتح", "Open");
    public static string ShowInFolder => T("إظهار في المجلد", "Show in folder");

    public static string DropHint => T("اسحب ملفات PDF إلى هنا لإرسالها إلى هاتفك",
        "Drop PDFs here to send them to your phone");
    public static string AddPdf => T("إضافة PDF…", "Add PDF…");
    public static string PdfFilter => T("ملفات PDF|*.pdf", "PDF files|*.pdf");
    public static string Copying => T("جارٍ نسخ الملفات…", "Copying files…");
    public static string Moving => T("جارٍ نقل الملفات إلى المجلد الجديد…", "Moving the files to the new folder…");

    public static string Switching => T("جارٍ الانتقال إلى المجلد الجديد…", "Switching to the new folder…");

    /// <summary>What became of files that were dropped on the window.</summary>
    public static string Imported(ImportResult result)
    {
        var parts = new List<string>();
        if (result.Copied.Count > 0)
            parts.Add(Arabic
                ? $"{(IsFew(result.Copied.Count) ? "نُسخت" : "نُسخ")} {Files(result.Copied.Count)}."
                : $"{Files(result.Copied.Count)} copied.");
        if (result.Skipped.Count > 0)
            parts.Add(T("لم يُنسخ: ", "Not copied: ")
                + Some(result.Skipped.Select(s => $"{InText(s.Name)} ({Reason(s.Reason)})").ToList()) + ".");
        if (result.TooLarge.Count > 0)
            parts.Add(T("أكبر من 500 ميغابايت، فتبقى على الكمبيوتر ولا تُرسل إلى الهاتف: ",
                "Larger than 500 MB, so kept on this computer and not sent to the phone: ") + Names(result.TooLarge) + ".");
        return string.Join(' ', parts);
    }

    public static string Reason(SkipReason reason) => reason switch
    {
        SkipReason.NotPdf => T("ليس ملف PDF", "not a PDF"),
        SkipReason.Folder => T("مجلد", "a folder"),
        SkipReason.AlreadyThere => T("موجود في المجلد أصلًا", "already in the folder"),
        _ => T("تعذّرت قراءته أو نسخه", "could not be read or copied"),
    };

    public static string Address => T("عنوان هذا الكمبيوتر، لإدخاله يدويًا في الهاتف:",
        "This computer's address, to enter by hand on the phone:");
    public static string Copy => T("نسخ", "Copy");
    public static string Copied => T("نُسخ ✓", "Copied ✓");
    public static string AddressChanged => T(
        "تغيّر عنوان هذا الكمبيوتر. إن لم يجده الهاتف، فأدخل العنوان الجديد في الهاتف: الإعدادات ← ربط بالكمبيوتر.",
        "This computer's address changed. If the phone can't find it, enter the new address on the phone: Settings → Link to computer.");

    public static string Folder => T("المجلد:", "Folder:");
    public static string ChangeFolder => T("تغيير المجلد…", "Change folder…");
    public static string FolderMissingStatus => T("المزامنة متوقفة: المجلد غير موجود", "Sync is paused: the folder is missing");
    public static string FolderMissing(string folder) => string.Format(T(
        "المجلد غير موجود: {0}\nلم يُحذف شيء. صِل القرص أو الشبكة فتعود المزامنة وحدها، أو اختر مجلدًا آخر.",
        "The folder is missing: {0}\nNothing was deleted. Connect the drive or network and sync goes on by itself, or choose another folder."),
        Ltr(folder));

    public static string OtherFolder(string folder) => string.Format(T(
        "في هذا المكان قرص أو مجلد آخر، وليس مجلد المزامنة: {0}\nلم يُقرأ منه شيء ولم يُكتب فيه شيء. أعد القرص الصحيح فتعود المزامنة وحدها، أو اختر مجلدًا آخر.",
        "A different drive or folder is there now, not the sync folder: {0}\nNothing was read from it or written to it. Connect the right one and sync goes on by itself, or choose another folder."),
        Ltr(folder));
    /// <summary>What "Use it anyway" leads to.</summary>
    public static string UseAnywayNote(int pdfs) => pdfs == 0
        ? T("لا توجد في هذا المجلد ملفات PDF سترسل إلى هواتفك.", "There are no PDFs in this folder that would be sent to your phones.")
        : T($"إن استعملته، سترسل ملفات PDF التي فيه إلى هواتفك المرتبطة (العدد: {pdfs}).",
            $"If you use it, the PDFs in it will be sent to your linked phones ({pdfs}).");
    public static string FolderNotReady(string folder) => string.Format(T(
        "لا يمكن قراءة المجلد بعد: {0}\nقد يكون برنامج آخر يستعمله، أو لم تعمل خدمة التخزين السحابي بعد. تبدأ المزامنة وحدها عندما يصبح جاهزًا.",
        "The folder cannot be read yet: {0}\nAnother program may be using it, or the cloud service is not running yet. Sync starts by itself when it is ready."),
        Ltr(folder));
    public static string UseAnyway => T("استعماله على أي حال", "Use it anyway");

    public static string PickFolder => T("اختر المجلد الذي تُحفظ فيه الملفات", "Choose the folder to keep the files in");
    public static string MoveQuestion => T("هل تريد نقل ملفاتك إلى المجلد الجديد؟", "Move your files to the new folder?");
    public static string StartThereQuestion => T("هل تريد البدء في المجلد الجديد؟", "Start in the new folder?");
    public static string MoveFiles => T("نقل الملفات إليه", "Move the files there");
    public static string MoveFilesNote(int count) => T(
        $"تُنقل ملفات المزامنة ({Files(count)}) وتبقى الملفات الأخرى في مكانها.",
        $"The synced files ({Files(count)}) are moved. Anything else stays where it is.");
    public static string StartWithout => T("البدء هناك من دون الملفات", "Start there without them");
    public static string StartWithoutNote => T("تبقى الملفات الحالية في المجلد القديم، ولا يُرسل شيء منها مرة أخرى.",
        "The present files stay in the old folder, and none of them is sent again.");
    public static string CannotMove => T("لا يمكن نقل الملفات:", "The files cannot be moved:");

    public static string Problem(FolderCheck check) => check.Problem switch
    {
        FolderProblem.Same => T("هذا هو المجلد المستعمل الآن.", "This is the folder in use now."),
        FolderProblem.InsideCurrent => T("هذا المجلد داخل المجلد الحالي. اختر مجلدًا خارجه.",
            "This folder is inside the present one. Choose one outside it."),
        FolderProblem.InsideState => T("هذا المجلد مخصص لبيانات البرنامج نفسه. اختر مجلدًا آخر.",
            "This folder is for the app's own data. Choose another one."),
        FolderProblem.CurrentMissing => T("المجلد الحالي غير موجود الآن.", "The present folder is not there now."),
        FolderProblem.NotWritable => T("لا يستطيع البرنامج الكتابة في هذا المجلد. اختر مجلدًا آخر.",
            "The app cannot write to this folder. Choose another one."),
        FolderProblem.NameClash => T("في المجلد الجديد ملفات بالأسماء نفسها: ", "The new folder already has files with the same names: ")
            + Names(check.Clashes),
        FolderProblem.NoSpace => string.Format(T("لا توجد مساحة كافية هناك. المطلوب {0} ميغابايت.",
            "There is not enough space there. {0} MB are needed."), Math.Max(1, check.Bytes / 1_000_000)),
        _ => "",
    };

    /// <summary>What to know before using the folder, one point per line. Empty if there is nothing.</summary>
    public static string Warnings(FolderCheck check)
    {
        var lines = new List<string>();
        if (check.Warnings.HasFlag(FolderWarning.Cloud))
            lines.Add(T("المجلد داخل خدمة تخزين سحابي، فقد تُرفع ملفاتك إلى الإنترنت.",
                "The folder belongs to a cloud service, so your files may be uploaded to the internet."));
        if (check.Warnings.HasFlag(FolderWarning.Removable))
            lines.Add(T("المجلد على قرص قابل للإزالة. تتوقف المزامنة ما دام القرص غير موصول.",
                "The folder is on a removable drive. Sync pauses while the drive is not connected."));
        if (check.Warnings.HasFlag(FolderWarning.Network))
            lines.Add(T("المجلد على الشبكة. تتوقف المزامنة ما دام غير متاح.",
                "The folder is on the network. Sync pauses while it cannot be reached."));
        if (check.PdfsAlreadyThere > 0)
            lines.Add(string.Format(T("ملفات PDF الموجودة هناك أصلًا سترسل إلى هواتفك المرتبطة (العدد: {0}).",
                "PDFs that are already there will be sent to your linked phones ({0})."), check.PdfsAlreadyThere));
        return string.Join('\n', lines);
    }

    public static string MoveFailed(FolderMoveException error) => string.Format(T(
        "لم تُنقل الملفات، وهي كلها في المجلد القديم كما كانت. السبب: {0}",
        "The files were not moved. All of them are in the old folder as before. Reason: {0}"),
        error.FileName is { } name ? $"{InText(name)}: {error.Message}" : error.Message);

    public static string Unreadable(FileUnreadableException error) => string.Format(T(
        "لم يتغيّر المجلد، لأن هذا الملف مفتوح في برنامج آخر ولا يمكن قراءته: {0}. أغلقه ثم أعد المحاولة.",
        "The folder was not changed, because this file is open in another program and cannot be read: {0}. Close it and try again."),
        InText(error.FileName));

    public static string LeftBehind(int count) => T(
        $"نُقلت الملفات. بقي في المجلد القديم {Files(count)}، لأنها مفتوحة في برنامج آخر أو تغيّرت أثناء النقل.",
        $"The files were moved. {Files(count)} stayed in the old folder, being open in another program or changed meanwhile.");

    /// <summary>A path keeps its order inside Arabic text.</summary>
    public static string Ltr(string path) => Arabic ? $"\u202A{path}\u202C" : path;

    /// <summary>
    /// A file name that ends as people expect: "عقد 2026.pdf" keeps "2026.pdf" together instead of showing
    /// "pdf.2026".
    /// </summary>
    public static string NameInText(string name)
    {
        var start = Path.GetFileNameWithoutExtension(name).Length;
        var end = start;
        while (start > 0 && !char.IsLetter(name[start - 1])) start--;
        if (start == end) return name; // Letters up to the dot: that is shown as it should be.
        while (start < name.Length && char.IsWhiteSpace(name[start])) start++;
        return start > 0 && IsArabic(name[..start].Last(c => char.IsLetter(c))) ? name.Insert(start, "\u200E") : name;
    }

    /// <summary>
    /// A file or phone name inside a sentence. It reads in its own direction and does not pull along what
    /// follows it.
    /// </summary>
    public static string InText(string name) =>
        ReadsFromTheRight(name) ? $"\u202B{NameInText(name)}\u202C{(Arabic ? '\u200F' : '\u200E')}"
        : Arabic ? $"\u202A{name}\u202C\u200F"
        : name;

    public static bool ReadsFromTheRight(string text) => text.FirstOrDefault(char.IsLetter) is var first && IsArabic(first);

    private static bool IsArabic(char letter) => letter is (>= '\u0590' and <= '\u08FF') or (>= '\uFB1D' and <= '\uFEFC');

    /// <summary>Between two parts of a line.</summary>
    public const string Dot = "  ·  ";

    private static string Names(IReadOnlyList<string> names) => Some(names.Select(InText).ToList());

    private static string Some(IReadOnlyList<string> items)
    {
        var shown = string.Join(ListSeparator, items.Take(MaxNames));
        return items.Count <= MaxNames ? shown
            : string.Format(T("{0} و{1} غيرها", "{0} and {1} more"), shown, items.Count - MaxNames);
    }
}
