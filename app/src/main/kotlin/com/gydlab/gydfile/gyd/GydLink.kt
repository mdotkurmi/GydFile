package com.gydlab.gydfile.gyd

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import com.gydlab.gydfile.core.gyd.DocMatch
import com.gydlab.platform.client.CoreEvent
import com.gydlab.platform.client.CoreWriter
import com.gydlab.platform.client.MemoryReader
import com.gydlab.platform.contract.Category
import com.gydlab.platform.contract.EntityKind
import com.gydlab.platform.contract.Source
import java.io.File

/**
 * Phase 3: GydFile's link to GydCore. Reads recent purchases, bookings and payments to file
 * documents against, and writes "document filed" and warranty events back. Everything here is a
 * no-op on Android 11 and older and when GydCore is not installed: GydFile works on its own.
 */
object GydLink {
    private const val TAG = "GydFile"
    private const val DAY = 86_400_000L

    /** Kinds of item a document can belong to. */
    private val FILEABLE = setOf(
        Category.PURCHASE, Category.PAYMENT, Category.SUBSCRIPTION, Category.REFUND, Category.TRAVEL,
        Category.BOOKING, Category.APPLICATION, Category.COMPLAINT, Category.POLICY,
    ).map { it.name }.toSet()

    fun supported(): Boolean = Build.VERSION.SDK_INT >= 31

    fun available(ctx: Context): Boolean = supported() && runCatching { MemoryReader(ctx).isAvailable() }.getOrDefault(false)

    /** Items from the last [days] days that a document could belong to, with their references and amounts. */
    fun candidates(ctx: Context, days: Int = 60): List<DocMatch.Candidate> {
        if (!supported()) return emptyList()
        return try {
            val reader = MemoryReader(ctx)
            val since = System.currentTimeMillis() - days * DAY
            val items = reader.items(limit = 500)?.filter { it.tsStart >= since && it.category?.name in FILEABLE } ?: return emptyList()
            val ents = reader.entitiesSince(since)?.groupBy { it.itemId } ?: emptyMap()
            items.map { i ->
                val e = ents[i.id].orEmpty()
                DocMatch.Candidate(
                    i.id, i.category!!.name, i.title, i.tsStart,
                    refs = e.filter { it.kind?.isReference == true }.map { it.value },
                    amounts = e.filter { it.kind == EntityKind.AMOUNT }.map { it.value },
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "reading GydCore failed", e); emptyList()
        }
    }

    /** The link GydCore stores for a filed document; opens it in GydFile. */
    fun ownerUri(path: String, warranty: Boolean = false): String =
        Uri.Builder().scheme("gydfile").authority("open").appendQueryParameter("path", path)
            .apply { if (warranty) appendQueryParameter("warranty", "1") }.build().toString()

    /** Tells GydCore a document was filed with item [itemId]. */
    suspend fun filed(ctx: Context, f: File, itemId: String, folder: String, reasons: List<String>) = write(ctx) {
        CoreEvent(
            source = Source.GYDFILE, title = "Filed ${f.name}",
            text = "Filed in Documents/$folder: ${reasons.joinToString(", ")}",
            appLabel = "GydFile", category = Category.DOCUMENT_FILED.name,
            ownerUri = ownerUri(f.path), linkItemId = itemId,
        )
    }

    /** Adds or updates the warranty for the invoice at [f]; [endsAt] null removes it. */
    suspend fun warranty(ctx: Context, f: File, product: String, months: Int?, endsAt: Long?) = write(ctx) {
        if (endsAt == null) CoreEvent(
            source = Source.GYDFILE, title = "Warranty removed", text = f.name,
            ownerUri = ownerUri(f.path, warranty = true), deleted = true,
        ) else CoreEvent(
            source = Source.GYDFILE, title = "Warranty: $product",
            text = "${months ?: "?"} months warranty, invoice ${f.name}",
            appLabel = "GydFile", category = Category.WARRANTY.name,
            ownerUri = ownerUri(f.path, warranty = true), dueAt = endsAt, replace = true,
        )
    }

    private suspend fun write(ctx: Context, event: () -> CoreEvent): Boolean {
        if (!supported()) return false
        return try {
            val r = CoreWriter(ctx).write(event())
            Log.d(TAG, "GydCore write: $r")
            r is CoreWriter.Result.Sent
        } catch (e: Exception) {
            Log.w(TAG, "GydCore write failed", e); false
        }
    }
}
