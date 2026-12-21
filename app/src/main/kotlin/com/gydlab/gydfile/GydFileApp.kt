package com.gydlab.gydfile

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import android.app.NotificationChannel
import android.app.NotificationManager
import com.gydlab.gydfile.core.journal.Journal
import com.gydlab.gydfile.core.journal.RecycleBin
import com.gydlab.gydfile.core.journal.Undoer
import com.gydlab.gydfile.core.sort.DownloadSorter
import com.gydlab.gydfile.data.CloudAuth
import com.gydlab.gydfile.data.ConnectionStore
import com.gydlab.gydfile.data.DriveAuth
import com.gydlab.gydfile.data.Locations
import com.gydlab.gydfile.data.Materializer
import com.gydlab.gydfile.data.MediaQueries
import com.gydlab.gydfile.data.OpenWith
import com.gydlab.gydfile.data.Settings
import com.gydlab.gydfile.data.TransferManager
import com.gydlab.gydfile.work.DownloadWatch
import com.gydlab.gydfile.work.FlowWorker
import com.gydlab.gydfile.core.flows.FlowStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.File
import java.security.Security

class GydFileApp : Application(), ImageLoaderFactory {
    /** Work that should outlive a screen: copies, scans, the recycle bin clean-up. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var settings: Settings; private set
    lateinit var connections: ConnectionStore; private set
    lateinit var drive: DriveAuth; private set
    lateinit var clouds: CloudAuth; private set
    lateinit var locations: Locations; private set
    lateinit var journal: Journal; private set
    lateinit var bin: RecycleBin; private set
    lateinit var undoer: Undoer; private set
    lateinit var transfers: TransferManager; private set
    lateinit var sorter: DownloadSorter; private set
    lateinit var openWith: OpenWith; private set
    lateinit var media: MediaQueries; private set
    lateinit var materializer: Materializer; private set
    lateinit var flows: FlowStore; private set
    lateinit var index: com.gydlab.gydfile.data.MediaIndex; private set
    lateinit var certs: com.gydlab.gydfile.data.CertStore; private set

    override fun onCreate() {
        super.onCreate()
        app = this
        // SFTP needs the full BouncyCastle; Android ships a cut-down copy under the same name.
        Security.removeProvider("BC")
        Security.insertProviderAt(BouncyCastleProvider(), 1)

        val data = File(filesDir, "gydfile")
        settings = Settings(this)
        connections = ConnectionStore(File(data, "connections.json"))
        drive = DriveAuth(this)
        clouds = CloudAuth(this, connections)
        locations = Locations(this, connections, drive, clouds)
        journal = Journal(File(data, "journal.jsonl"))
        bin = RecycleBin(File(data, "trash.json"), locations.resolver)
        undoer = Undoer(locations.resolver, bin)
        transfers = TransferManager(this, scope, journal)
        sorter = DownloadSorter(File(data, "sorter.json"))
        openWith = OpenWith(this)
        media = MediaQueries(this)
        materializer = Materializer(this)
        flows = FlowStore(File(data, "flows.json"))
        index = com.gydlab.gydfile.data.MediaIndex(this)
        certs = com.gydlab.gydfile.data.CertStore(File(data, "certs"))

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_TRANSFERS, "Copies and moves", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_SORT, "Sort new downloads", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_FILE, "File documents with GydCore", NotificationManager.IMPORTANCE_DEFAULT))

        DownloadWatch.schedule(this)
        FlowWorker.schedule(this)
        com.gydlab.gydfile.gyd.FilingWorker.schedule(this)
        if (settings.backgroundChecks) com.gydlab.gydfile.work.InsightWorker.schedule(this)
        // The PDF editor's fonts and glyph lists.
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(this)
        scope.launch { runCatching { bin.purgeOld(); journal.prune() } }
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this).components { add(VideoFrameDecoder.Factory()) }.crossfade(true).build()

    companion object {
        const val CH_TRANSFERS = "transfers"
        const val CH_SORT = "sort"
        const val CH_FILE = "file"
        lateinit var app: GydFileApp; private set
    }
}
