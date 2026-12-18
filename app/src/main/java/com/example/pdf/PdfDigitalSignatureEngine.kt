package com.example.pdf

import android.content.Context
import android.net.Uri
import com.example.data.PdfDocumentEntity
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.SignatureInterface
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoGeneratorBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Security
import java.security.cert.Certificate
import java.security.cert.X509Certificate
import java.util.Calendar
import java.util.Date

/**
 * Applies a standard PKCS#7 (CMS) digital signature to an existing PDF, using PdfBox-Android's
 * incremental-save signing flow (the same pattern as PDFBox's own official signing examples) and
 * BouncyCastle for the certificate and CMS signature construction — there is no public Android
 * API to create an X.509 certificate, so a pure-JDK/Android implementation isn't possible.
 *
 * The signing identity is a locally generated, self-signed certificate — not one issued by a
 * trusted Certificate Authority. PDF viewers will show the signature as cryptographically valid
 * (document untampered since signing) but will flag the signer's identity as unverified/untrusted,
 * same as any self-signed certificate. That's the expected, disclosed behavior of this feature:
 * it proves "signed by whoever holds this app's local key, and unmodified since", not legal
 * identity verification.
 */
object PdfDigitalSignatureEngine {

    private const val IDENTITY_KEY_ALIAS = "signer"
    // Protects the local PKCS12 identity file only; the file itself lives in this app's
    // private storage and is not reachable by other apps, so this does not need to be a secret.
    private const val IDENTITY_PASSWORD = "master-pdf-local-signer"
    private const val CERT_VALIDITY_YEARS = 10L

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

    private fun ensureBouncyCastleProvider() {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(BouncyCastleProvider())
        }
    }

    /** Loads this app's local signing identity, generating a fresh self-signed one on first use. */
    private fun getOrCreateSigningIdentity(context: Context, signerName: String): Pair<PrivateKey, X509Certificate> {
        val identityFile = File(ensureDir(context, "signatures"), "identity.p12")
        val password = IDENTITY_PASSWORD.toCharArray()

        if (identityFile.exists()) {
            try {
                val keyStore = KeyStore.getInstance("PKCS12", BouncyCastleProvider.PROVIDER_NAME)
                FileInputStream(identityFile).use { keyStore.load(it, password) }
                val key = keyStore.getKey(IDENTITY_KEY_ALIAS, password) as? PrivateKey
                val cert = keyStore.getCertificate(IDENTITY_KEY_ALIAS) as? X509Certificate
                if (key != null && cert != null) return key to cert
            } catch (_: Exception) {
                // Corrupt or unreadable identity file — fall through and regenerate it below.
            }
        }

        val keyPairGenerator = KeyPairGenerator.getInstance("RSA")
        keyPairGenerator.initialize(2048)
        val keyPair = keyPairGenerator.generateKeyPair()

        val now = Date()
        val notAfter = Date(now.time + CERT_VALIDITY_YEARS * 365 * 24 * 60 * 60 * 1000)
        val serial = BigInteger.valueOf(System.currentTimeMillis())
        val subject = X500Name("CN=${signerName.ifBlank { "Master PDF User" }}")
        val certBuilder = JcaX509v3CertificateBuilder(subject, serial, now, notAfter, subject, keyPair.public)
        val contentSigner = JcaContentSignerBuilder("SHA256withRSA").build(keyPair.private)
        val certHolder = certBuilder.build(contentSigner)
        val certificate = JcaX509CertificateConverter()
            .setProvider(BouncyCastleProvider.PROVIDER_NAME)
            .getCertificate(certHolder)

        val keyStore = KeyStore.getInstance("PKCS12", BouncyCastleProvider.PROVIDER_NAME)
        keyStore.load(null, null)
        keyStore.setKeyEntry(IDENTITY_KEY_ALIAS, keyPair.private, password, arrayOf<Certificate>(certificate))
        FileOutputStream(identityFile).use { keyStore.store(it, password) }

        return keyPair.private to certificate
    }

    private fun signContent(content: InputStream, privateKey: PrivateKey, certificate: X509Certificate): ByteArray {
        val generator = CMSSignedDataGenerator()
        val signerInfoGenerator = JcaSimpleSignerInfoGeneratorBuilder()
            .setProvider(BouncyCastleProvider.PROVIDER_NAME)
            .build("SHA256withRSA", privateKey, certificate)
        generator.addSignerInfoGenerator(signerInfoGenerator)
        generator.addCertificates(JcaCertStore(listOf(certificate)))
        val signedData = generator.generate(CMSProcessableByteArray(content.readBytes()), false)
        return signedData.encoded
    }

    /**
     * Signs [sourceDoc] and writes the result as a new PDF file. [signerName] becomes both the
     * self-signed certificate's CN (on first use) and the visible signature's "Name" field.
     */
    fun signPdf(
        context: Context,
        title: String,
        sourceDoc: PdfDocumentEntity,
        signerName: String,
        reason: String
    ): Result<File> {
        return try {
            ensureBouncyCastleProvider()
            val (privateKey, certificate) = getOrCreateSigningIdentity(context, signerName)
            val document = openDocument(context, sourceDoc)
                ?: return Result.failure(IllegalStateException("Could not open this PDF file."))
            document.use { doc ->
                val signature = PDSignature().apply {
                    setFilter(PDSignature.FILTER_ADOBE_PPKLITE)
                    setSubFilter(PDSignature.SUBFILTER_ADBE_PKCS7_DETACHED)
                    name = signerName.ifBlank { "Master PDF User" }
                    if (reason.isNotBlank()) this.reason = reason
                    signDate = Calendar.getInstance()
                }
                val signatureInterface = SignatureInterface { content -> signContent(content, privateKey, certificate) }
                doc.addSignature(signature, signatureInterface)
                val outFile = uniqueFile(context, "signed", title)
                FileOutputStream(outFile).use { out -> doc.saveIncremental(out) }
                Result.success(outFile)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
