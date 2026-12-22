package com.gydlab.gydfile.backup

import com.gydlab.platform.client.backup.GydBackupAgent

/**
 * Phase 6: GydCore backs up GydFile's settings, filing rules, flows, memos and certificates.
 * Left out: cloud sign-ins and saved server passwords (locked to this phone's Keystore, so they
 * can't open on a new phone; sign in again there) and the vault (its own encrypted space).
 */
class CoreBackupAgent : GydBackupAgent() {
    override val folders = listOf("files/gydfile")
    override fun skip(path: String) =
        path == "shared_prefs/cloud-auth.xml" || path == "shared_prefs/vault.xml" ||
            path == "files/gydfile/connections.json" || path.startsWith("files/vault/")
}
