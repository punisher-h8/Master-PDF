package com.example.pdf

import android.content.Context
import android.net.Uri
import com.example.data.PdfDocumentEntity
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import java.io.File

enum class PdfFormFieldType { TEXT, CHECKBOX, RADIO, CHOICE }

data class PdfFormField(
    val fullyQualifiedName: String,
    val label: String,
    val type: PdfFormFieldType,
    val value: String,
    val options: List<String> = emptyList(),
    val isReadOnly: Boolean = false
)

/**
 * Reads and fills AcroForm fields in an existing PDF. Android's own `PdfRenderer` only
 * rasterizes pages — it has no API for form fields — so this relies on PdfBox-Android, the only
 * practical way to parse/write PDF objects (xref, filters, field dictionaries) on-device.
 */
object PdfFormEngine {

    private fun ensureDir(context: Context, name: String): File =
        File(context.filesDir, name).apply { if (!exists()) mkdirs() }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.trim()
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .replace(Regex("[^\\p{L}\\p{N}._\\- ]"), "_")
            .trim()
        return if (cleaned.isEmpty()) "Document_${System.currentTimeMillis()}" else cleaned
    }

    private fun uniqueFile(context: Context, folder: String, title: String): File {
        val dir = ensureDir(context, folder)
        val base = sanitizeFileName(title)
        var candidate = File(dir, "$base.pdf")
        var idx = 1
        while (candidate.exists()) {
            candidate = File(dir, "${base}_$idx.pdf")
            idx++
        }
        return candidate
    }

    private fun openDocument(context: Context, sourceDoc: PdfDocumentEntity): PDDocument? {
        return try {
            if (sourceDoc.isLocalFile) {
                val file = File(sourceDoc.uriString)
                if (!file.exists()) return null
                PDDocument.load(file)
            } else {
                val uri = Uri.parse(sourceDoc.uriString)
                context.contentResolver.openInputStream(uri)?.use { input -> PDDocument.load(input) }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fieldType(field: PDField): PdfFormFieldType? = when (field) {
        is PDCheckBox -> PdfFormFieldType.CHECKBOX
        is PDRadioButton -> PdfFormFieldType.RADIO
        is PDChoice -> PdfFormFieldType.CHOICE
        is PDTextField -> PdfFormFieldType.TEXT
        // Signature fields and any other unsupported widget type are left out entirely —
        // digitally signing a PDF is a different feature from filling plain form fields.
        else -> null
    }

    /** True if the PDF has at least one fillable (non-signature) AcroForm field. */
    fun hasFillableForm(context: Context, sourceDoc: PdfDocumentEntity): Boolean {
        val document = openDocument(context, sourceDoc) ?: return false
        return try {
            val acroForm = document.documentCatalog?.acroForm ?: return false
            acroForm.fieldTree.any { fieldType(it) != null }
        } catch (_: Exception) {
            false
        } finally {
            runCatching { document.close() }
        }
    }

    /**
     * Lists every fillable field with its current value and, for checkboxes/radio/choice
     * fields, its available options.
     */
    fun listFormFields(context: Context, sourceDoc: PdfDocumentEntity): List<PdfFormField> {
        val document = openDocument(context, sourceDoc) ?: return emptyList()
        return try {
            val acroForm = document.documentCatalog?.acroForm ?: return emptyList()
            acroForm.fieldTree.mapNotNull { field -> runCatching { toFormField(field) }.getOrNull() }
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { document.close() }
        }
    }

    private fun toFormField(field: PDField): PdfFormField? {
        val type = fieldType(field) ?: return null
        val name = field.fullyQualifiedName ?: return null
        val options = when (field) {
            is PDRadioButton -> runCatching { field.onValues.toList() }.getOrDefault(emptyList())
            is PDChoice -> runCatching { field.options.toList() }.getOrDefault(emptyList())
            else -> emptyList()
        }
        return PdfFormField(
            fullyQualifiedName = name,
            label = field.partialName?.takeIf { it.isNotBlank() } ?: name,
            type = type,
            value = runCatching { field.valueAsString }.getOrDefault(""),
            options = options,
            isReadOnly = runCatching { field.isReadOnly }.getOrDefault(false)
        )
    }

    /**
     * Fills the named fields (fully-qualified field name -> new value) and saves a new PDF.
     * Checkbox values are matched case-insensitively against "yes"/"true"/"on" to mean checked;
     * anything else (including blank) means unchecked. Radio/choice values must match one of the
     * field's reported [PdfFormField.options].
     */
    fun fillFormFields(
        context: Context,
        title: String,
        sourceDoc: PdfDocumentEntity,
        values: Map<String, String>
    ): File? {
        if (values.isEmpty()) return null
        val document = openDocument(context, sourceDoc) ?: return null
        return try {
            val acroForm = document.documentCatalog?.acroForm ?: return null
            var appliedAny = false
            acroForm.fieldTree.forEach { field ->
                val newValue = values[field.fullyQualifiedName] ?: return@forEach
                if (fieldType(field) == null || runCatching { field.isReadOnly }.getOrDefault(false)) return@forEach
                val applied = runCatching { applyValue(field, newValue) }.isSuccess
                if (applied) appliedAny = true
            }
            if (!appliedAny) return null
            val outFile = uniqueFile(context, "pdfs", title)
            document.save(outFile)
            outFile
        } catch (_: Exception) {
            null
        } finally {
            runCatching { document.close() }
        }
    }

    private fun applyValue(field: PDField, newValue: String) {
        if (field is PDCheckBox) {
            val isChecked = newValue.equals("yes", ignoreCase = true) ||
                newValue.equals("true", ignoreCase = true) ||
                newValue.equals("on", ignoreCase = true)
            if (isChecked) field.check() else field.unCheck()
        } else {
            field.setValue(newValue)
        }
    }
}
