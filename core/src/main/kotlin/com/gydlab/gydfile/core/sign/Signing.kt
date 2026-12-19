package com.gydlab.gydfile.core.sign

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaCertStore
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Date

/** A signing certificate and its private key, as a .p12 / .pfx file holds them. */
class Identity(val key: PrivateKey, val chain: List<X509Certificate>) {
    val cert get() = chain.first()
    val name: String get() = part(BCStyle.CN) ?: cert.subjectX500Principal.name
    val email: String? get() = part(BCStyle.E)
    val issuer: String get() = X500Name(cert.issuerX500Principal.name).getRDNs(BCStyle.CN).firstOrNull()?.first?.value?.toString() ?: cert.issuerX500Principal.name
    val selfSigned get() = cert.subjectX500Principal == cert.issuerX500Principal
    val validUntil: Date get() = cert.notAfter
    val expired get() = cert.notAfter.before(Date())
    private fun part(id: org.bouncycastle.asn1.ASN1ObjectIdentifier) =
        X500Name(cert.subjectX500Principal.name).getRDNs(id).firstOrNull()?.first?.value?.toString()
}

object Certificates {
    private val bc = BouncyCastleProvider()

    /** Makes a person's own signing certificate (RSA 2048, SHA-256), saved as a password-protected .p12. */
    fun makeOwn(name: String, email: String, organisation: String, years: Int, password: CharArray): ByteArray {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }.generateKeyPair()
        val subject = X500NameBuilder(BCStyle.INSTANCE).apply {
            addRDN(BCStyle.CN, name)
            if (email.isNotBlank()) addRDN(BCStyle.E, email)
            if (organisation.isNotBlank()) addRDN(BCStyle.O, organisation)
        }.build()
        val now = System.currentTimeMillis()
        val builder = JcaX509v3CertificateBuilder(subject, BigInteger(64, SecureRandom()).abs(), Date(now - 60_000), Date(now + years * 365L * 86_400_000), subject, kp.public)
            .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
            .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature or KeyUsage.nonRepudiation))
            .addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(arrayOf(KeyPurposeId.id_kp_emailProtection, KeyPurposeId.getInstance(org.bouncycastle.asn1.ASN1ObjectIdentifier("1.3.6.1.5.5.7.3.36")))))
        val signer = JcaContentSignerBuilder("SHA256withRSA").setProvider(bc).build(kp.private)
        val cert = JcaX509CertificateConverter().setProvider(bc).getCertificate(builder.build(signer))
        val ks = KeyStore.getInstance("PKCS12", bc).apply { load(null, null) }
        ks.setKeyEntry("signing", kp.private, password, arrayOf(cert))
        return ByteArrayOutputStream().also { ks.store(it, password) }.toByteArray()
    }

    /** Opens a .p12 / .pfx file. Throws when the password is wrong or it holds no private key. */
    fun open(p12: ByteArray, password: CharArray): Identity {
        val ks = try { KeyStore.getInstance("PKCS12", bc).apply { load(p12.inputStream(), password) } }
            catch (e: Exception) { throw IOException("Wrong password, or not a certificate file") }
        for (alias in ks.aliases()) {
            if (!ks.isKeyEntry(alias)) continue
            val key = ks.getKey(alias, password) as? PrivateKey ?: continue
            val chain = ks.getCertificateChain(alias)?.map { it as X509Certificate } ?: continue
            return Identity(key, chain)
        }
        throw IOException("This file has no signing key in it")
    }
}

/** The signature itself: a detached CMS (PKCS #7) over the document's bytes, the form Adobe uses (adbe.pkcs7.detached). */
object CmsSigner {
    private val bc = BouncyCastleProvider()

    fun sign(content: InputStream, id: Identity): ByteArray {
        val algorithm = when (id.key.algorithm) { "EC", "ECDSA" -> "SHA256withECDSA"; else -> "SHA256withRSA" }
        val gen = CMSSignedDataGenerator()
        val signer = JcaContentSignerBuilder(algorithm).setProvider(bc).build(id.key)
        gen.addSignerInfoGenerator(JcaSignerInfoGeneratorBuilder(JcaDigestCalculatorProviderBuilder().setProvider(bc).build()).build(signer, id.cert))
        gen.addCertificates(JcaCertStore(id.chain))
        return gen.generate(CMSProcessableByteArray(content.readBytes()), false).encoded
    }
}
