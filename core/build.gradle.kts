plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    // Servers and clouds
    api("com.hierynomus:smbj:0.13.0")                 // SMB 2/3 (Windows shares, NAS)
    api("com.hierynomus:sshj:0.39.0")                 // SFTP
    api("commons-net:commons-net:3.11.1")             // FTP and FTPS
    api("com.squareup.okhttp3:okhttp:4.12.0")         // WebDAV and Google Drive
    // Archives
    api("net.lingala.zip4j:zip4j:2.11.5")             // ZIP with AES passwords
    api("org.apache.commons:commons-compress:1.27.1") // 7z, TAR, GZ, BZ2, XZ
    api("org.tukaani:xz:1.10")
    api("com.github.junrar:junrar:7.5.5")             // RAR (extract only)
    // Signing PDFs with a certificate
    api("org.bouncycastle:bcprov-jdk18on:1.79")
    api("org.bouncycastle:bcpkix-jdk18on:1.79")

    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}

tasks.test { useJUnitPlatform() }
