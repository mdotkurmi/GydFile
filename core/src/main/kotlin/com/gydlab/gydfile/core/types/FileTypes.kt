package com.gydlab.gydfile.core.types

/** The family a file type belongs to. It decides the icon colour. */
enum class Family { IMAGE, VIDEO, AUDIO, PDF, WORD, SHEET, SLIDE, TEXT, CODE, ARCHIVE, APP, ELECTRONICS, CAD, DESIGN, FONT, BOOK, DATA, WEB, SYSTEM }

/** The picture drawn inside a file icon. The app maps each glyph to a drawing. */
enum class Glyph { IMAGE, VIDEO, AUDIO, LINES, PDF, SHEET, SLIDE, MARKDOWN, CODE, ARCHIVE, APK, CHIP, LAYERS, DRILL, CUBE, CAD, DESIGN, FONT, BOOK, PERSON, CALENDAR, DATABASE, KEY, DISC, WEB, MAIL, SUBTITLE, DOWNLOAD, WINDOWS, FIRMWARE, UNKNOWN }

/** What GydFile's own viewers can open, so a file is never flagged "No app" when GydFile shows it. */
enum class Viewer { IMAGE, VIDEO, AUDIO, PDF, TEXT, OFFICE_WORD, OFFICE_SHEET, OFFICE_SLIDES, ARCHIVE, GERBER, HEX, NONE }

data class FileType(
    val extension: String,
    val family: Family,
    /** Short text on the icon's label, at most five characters. */
    val label: String,
    val glyph: Glyph,
    /** The software or kind of file, shown under the file's name ("KiCad board"). */
    val belongsTo: String,
    val mime: String,
    val viewer: Viewer,
)

object FileTypes {
    val UNKNOWN = FileType("", Family.SYSTEM, "?", Glyph.UNKNOWN, "Unknown type", "application/octet-stream", Viewer.HEX)

    private fun t(ext: String, f: Family, label: String, g: Glyph, belongs: String, mime: String, v: Viewer) =
        FileType(ext, f, label, g, belongs, mime, v)

    private val all: List<FileType> = listOf(
        // Images
        t("jpg", Family.IMAGE, "JPG", Glyph.IMAGE, "Photo (JPEG)", "image/jpeg", Viewer.IMAGE),
        t("jpeg", Family.IMAGE, "JPG", Glyph.IMAGE, "Photo (JPEG)", "image/jpeg", Viewer.IMAGE),
        t("png", Family.IMAGE, "PNG", Glyph.IMAGE, "Image (PNG)", "image/png", Viewer.IMAGE),
        t("webp", Family.IMAGE, "WEBP", Glyph.IMAGE, "Web image", "image/webp", Viewer.IMAGE),
        t("heic", Family.IMAGE, "HEIC", Glyph.IMAGE, "Phone camera photo (HEIF)", "image/heic", Viewer.IMAGE),
        t("heif", Family.IMAGE, "HEIF", Glyph.IMAGE, "Phone camera photo (HEIF)", "image/heif", Viewer.IMAGE),
        t("gif", Family.IMAGE, "GIF", Glyph.IMAGE, "Animated image", "image/gif", Viewer.IMAGE),
        t("bmp", Family.IMAGE, "BMP", Glyph.IMAGE, "Bitmap image", "image/bmp", Viewer.IMAGE),
        t("dng", Family.IMAGE, "RAW", Glyph.IMAGE, "RAW camera photo (Lightroom)", "image/x-adobe-dng", Viewer.IMAGE),
        t("cr3", Family.IMAGE, "RAW", Glyph.IMAGE, "Canon RAW photo", "image/x-canon-cr3", Viewer.NONE),
        t("nef", Family.IMAGE, "RAW", Glyph.IMAGE, "Nikon RAW photo", "image/x-nikon-nef", Viewer.NONE),
        t("svg", Family.DESIGN, "SVG", Glyph.DESIGN, "Vector drawing", "image/svg+xml", Viewer.TEXT),
        t("psd", Family.DESIGN, "PSD", Glyph.DESIGN, "Adobe Photoshop", "image/vnd.adobe.photoshop", Viewer.NONE),
        t("ai", Family.DESIGN, "AI", Glyph.DESIGN, "Adobe Illustrator", "application/postscript", Viewer.NONE),
        t("fig", Family.DESIGN, "FIG", Glyph.DESIGN, "Figma", "application/octet-stream", Viewer.NONE),
        t("xcf", Family.DESIGN, "XCF", Glyph.DESIGN, "GIMP", "image/x-xcf", Viewer.NONE),
        t("cdr", Family.DESIGN, "CDR", Glyph.DESIGN, "CorelDRAW", "application/vnd.corel-draw", Viewer.NONE),
        // Video
        t("mp4", Family.VIDEO, "MP4", Glyph.VIDEO, "Video", "video/mp4", Viewer.VIDEO),
        t("mkv", Family.VIDEO, "MKV", Glyph.VIDEO, "Video (Matroska)", "video/x-matroska", Viewer.VIDEO),
        t("mov", Family.VIDEO, "MOV", Glyph.VIDEO, "QuickTime video", "video/quicktime", Viewer.VIDEO),
        t("avi", Family.VIDEO, "AVI", Glyph.VIDEO, "Video (AVI)", "video/x-msvideo", Viewer.VIDEO),
        t("webm", Family.VIDEO, "WEBM", Glyph.VIDEO, "Web video", "video/webm", Viewer.VIDEO),
        t("3gp", Family.VIDEO, "3GP", Glyph.VIDEO, "Phone video", "video/3gpp", Viewer.VIDEO),
        t("srt", Family.VIDEO, "SRT", Glyph.SUBTITLE, "Subtitles", "application/x-subrip", Viewer.TEXT),
        // Audio
        t("mp3", Family.AUDIO, "MP3", Glyph.AUDIO, "Music", "audio/mpeg", Viewer.AUDIO),
        t("flac", Family.AUDIO, "FLAC", Glyph.AUDIO, "Lossless music", "audio/flac", Viewer.AUDIO),
        t("wav", Family.AUDIO, "WAV", Glyph.AUDIO, "Audio recording", "audio/wav", Viewer.AUDIO),
        t("m4a", Family.AUDIO, "M4A", Glyph.AUDIO, "AAC audio", "audio/mp4", Viewer.AUDIO),
        t("aac", Family.AUDIO, "AAC", Glyph.AUDIO, "AAC audio", "audio/aac", Viewer.AUDIO),
        t("ogg", Family.AUDIO, "OGG", Glyph.AUDIO, "Ogg audio", "audio/ogg", Viewer.AUDIO),
        t("opus", Family.AUDIO, "OPUS", Glyph.AUDIO, "WhatsApp voice note", "audio/opus", Viewer.AUDIO),
        t("amr", Family.AUDIO, "AMR", Glyph.AUDIO, "Call or voice recording", "audio/amr", Viewer.AUDIO),
        t("mid", Family.AUDIO, "MIDI", Glyph.AUDIO, "MIDI music", "audio/midi", Viewer.NONE),
        // Documents
        t("pdf", Family.PDF, "PDF", Glyph.PDF, "PDF document", "application/pdf", Viewer.PDF),
        t("docx", Family.WORD, "DOCX", Glyph.LINES, "Microsoft Word", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", Viewer.OFFICE_WORD),
        t("doc", Family.WORD, "DOC", Glyph.LINES, "Word 97-2003", "application/msword", Viewer.NONE),
        t("odt", Family.WORD, "ODT", Glyph.LINES, "LibreOffice Writer", "application/vnd.oasis.opendocument.text", Viewer.NONE),
        t("rtf", Family.WORD, "RTF", Glyph.LINES, "Rich text", "application/rtf", Viewer.TEXT),
        t("xlsx", Family.SHEET, "XLSX", Glyph.SHEET, "Microsoft Excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", Viewer.OFFICE_SHEET),
        t("xls", Family.SHEET, "XLS", Glyph.SHEET, "Excel 97-2003", "application/vnd.ms-excel", Viewer.OFFICE_SHEET),
        t("ods", Family.SHEET, "ODS", Glyph.SHEET, "LibreOffice Calc", "application/vnd.oasis.opendocument.spreadsheet", Viewer.OFFICE_SHEET),
        t("csv", Family.SHEET, "CSV", Glyph.SHEET, "Table (CSV)", "text/csv", Viewer.OFFICE_SHEET),
        t("tsv", Family.SHEET, "TSV", Glyph.SHEET, "Table (TSV)", "text/tab-separated-values", Viewer.OFFICE_SHEET),
        t("pptx", Family.SLIDE, "PPTX", Glyph.SLIDE, "Microsoft PowerPoint", "application/vnd.openxmlformats-officedocument.presentationml.presentation", Viewer.OFFICE_SLIDES),
        t("ppt", Family.SLIDE, "PPT", Glyph.SLIDE, "PowerPoint 97-2003", "application/vnd.ms-powerpoint", Viewer.NONE),
        t("odp", Family.SLIDE, "ODP", Glyph.SLIDE, "LibreOffice Impress", "application/vnd.oasis.opendocument.presentation", Viewer.NONE),
        t("txt", Family.TEXT, "TXT", Glyph.LINES, "Plain text", "text/plain", Viewer.TEXT),
        t("md", Family.TEXT, "MD", Glyph.MARKDOWN, "Markdown", "text/markdown", Viewer.TEXT),
        t("log", Family.TEXT, "LOG", Glyph.LINES, "Log file", "text/plain", Viewer.TEXT),
        t("ini", Family.TEXT, "INI", Glyph.LINES, "Settings file", "text/plain", Viewer.TEXT),
        t("epub", Family.BOOK, "EPUB", Glyph.BOOK, "E-book", "application/epub+zip", Viewer.NONE),
        t("mobi", Family.BOOK, "MOBI", Glyph.BOOK, "Kindle book", "application/x-mobipocket-ebook", Viewer.NONE),
        t("one", Family.WORD, "ONE", Glyph.BOOK, "Microsoft OneNote", "application/onenote", Viewer.NONE),
        t("mpp", Family.SHEET, "MPP", Glyph.CALENDAR, "Microsoft Project", "application/vnd.ms-project", Viewer.NONE),
        t("vsdx", Family.DESIGN, "VSDX", Glyph.DESIGN, "Microsoft Visio", "application/vnd.ms-visio.drawing", Viewer.NONE),
        // Code and data
        t("py", Family.CODE, "PY", Glyph.CODE, "Python", "text/x-python", Viewer.TEXT),
        t("js", Family.CODE, "JS", Glyph.CODE, "JavaScript", "text/javascript", Viewer.TEXT),
        t("ts", Family.CODE, "TS", Glyph.CODE, "TypeScript", "text/plain", Viewer.TEXT),
        t("kt", Family.CODE, "KT", Glyph.CODE, "Kotlin (Android Studio)", "text/plain", Viewer.TEXT),
        t("java", Family.CODE, "JAVA", Glyph.CODE, "Java", "text/x-java", Viewer.TEXT),
        t("c", Family.CODE, "C", Glyph.CODE, "C source", "text/x-c", Viewer.TEXT),
        t("h", Family.CODE, "H", Glyph.CODE, "C header", "text/x-c", Viewer.TEXT),
        t("cpp", Family.CODE, "CPP", Glyph.CODE, "C++ source", "text/x-c++", Viewer.TEXT),
        t("ino", Family.CODE, "INO", Glyph.CODE, "Arduino IDE sketch", "text/plain", Viewer.TEXT),
        t("html", Family.WEB, "HTML", Glyph.WEB, "Web page", "text/html", Viewer.TEXT),
        t("htm", Family.WEB, "HTML", Glyph.WEB, "Web page", "text/html", Viewer.TEXT),
        t("css", Family.CODE, "CSS", Glyph.CODE, "Web styles", "text/css", Viewer.TEXT),
        t("json", Family.CODE, "JSON", Glyph.CODE, "Data (JSON)", "application/json", Viewer.TEXT),
        t("xml", Family.CODE, "XML", Glyph.CODE, "Data (XML)", "text/xml", Viewer.TEXT),
        t("yaml", Family.CODE, "YAML", Glyph.CODE, "Settings (YAML)", "text/yaml", Viewer.TEXT),
        t("yml", Family.CODE, "YAML", Glyph.CODE, "Settings (YAML)", "text/yaml", Viewer.TEXT),
        t("sh", Family.CODE, "SH", Glyph.CODE, "Shell script", "text/x-sh", Viewer.TEXT),
        t("bat", Family.CODE, "BAT", Glyph.CODE, "Windows script", "text/plain", Viewer.TEXT),
        t("ipynb", Family.CODE, "NB", Glyph.CODE, "Jupyter notebook", "application/x-ipynb+json", Viewer.TEXT),
        t("db", Family.DATA, "DB", Glyph.DATABASE, "SQLite database", "application/vnd.sqlite3", Viewer.HEX),
        t("sqlite", Family.DATA, "DB", Glyph.DATABASE, "SQLite database", "application/vnd.sqlite3", Viewer.HEX),
        // Archives and apps
        t("zip", Family.ARCHIVE, "ZIP", Glyph.ARCHIVE, "ZIP archive", "application/zip", Viewer.ARCHIVE),
        t("7z", Family.ARCHIVE, "7Z", Glyph.ARCHIVE, "7-Zip archive", "application/x-7z-compressed", Viewer.ARCHIVE),
        t("rar", Family.ARCHIVE, "RAR", Glyph.ARCHIVE, "WinRAR archive", "application/vnd.rar", Viewer.ARCHIVE),
        t("tar", Family.ARCHIVE, "TAR", Glyph.ARCHIVE, "TAR archive", "application/x-tar", Viewer.ARCHIVE),
        t("gz", Family.ARCHIVE, "GZ", Glyph.ARCHIVE, "Gzip archive", "application/gzip", Viewer.ARCHIVE),
        t("tgz", Family.ARCHIVE, "TGZ", Glyph.ARCHIVE, "TAR archive (gzip)", "application/gzip", Viewer.ARCHIVE),
        t("bz2", Family.ARCHIVE, "BZ2", Glyph.ARCHIVE, "Bzip2 archive", "application/x-bzip2", Viewer.ARCHIVE),
        t("xz", Family.ARCHIVE, "XZ", Glyph.ARCHIVE, "XZ archive", "application/x-xz", Viewer.ARCHIVE),
        t("iso", Family.ARCHIVE, "ISO", Glyph.DISC, "Disc image", "application/x-iso9660-image", Viewer.NONE),
        t("apk", Family.APP, "APK", Glyph.APK, "Android app", "application/vnd.android.package-archive", Viewer.ARCHIVE),
        t("apks", Family.APP, "APKS", Glyph.APK, "Split APK", "application/zip", Viewer.ARCHIVE),
        t("xapk", Family.APP, "XAPK", Glyph.APK, "APK with game data", "application/zip", Viewer.ARCHIVE),
        t("aab", Family.APP, "AAB", Glyph.APK, "App bundle (Android Studio)", "application/zip", Viewer.ARCHIVE),
        t("exe", Family.SYSTEM, "EXE", Glyph.WINDOWS, "Windows program", "application/x-msdownload", Viewer.HEX),
        t("msi", Family.SYSTEM, "MSI", Glyph.WINDOWS, "Windows installer", "application/x-msi", Viewer.HEX),
        t("dmg", Family.SYSTEM, "DMG", Glyph.DISC, "Mac disk image", "application/x-apple-diskimage", Viewer.HEX),
        // Electronics and CAD
        t("gbr", Family.ELECTRONICS, "GBR", Glyph.LAYERS, "Gerber (any PCB tool)", "application/vnd.gerber", Viewer.TEXT),
        t("ger", Family.ELECTRONICS, "GER", Glyph.LAYERS, "Gerber (any PCB tool)", "application/vnd.gerber", Viewer.TEXT),
        t("gtl", Family.ELECTRONICS, "GTL", Glyph.LAYERS, "Gerber top copper", "application/vnd.gerber", Viewer.TEXT),
        t("gbl", Family.ELECTRONICS, "GBL", Glyph.LAYERS, "Gerber bottom copper", "application/vnd.gerber", Viewer.TEXT),
        t("gto", Family.ELECTRONICS, "GTO", Glyph.LAYERS, "Gerber top silkscreen", "application/vnd.gerber", Viewer.TEXT),
        t("gts", Family.ELECTRONICS, "GTS", Glyph.LAYERS, "Gerber top solder mask", "application/vnd.gerber", Viewer.TEXT),
        t("gko", Family.ELECTRONICS, "GKO", Glyph.LAYERS, "Gerber board outline", "application/vnd.gerber", Viewer.TEXT),
        t("drl", Family.ELECTRONICS, "DRL", Glyph.DRILL, "NC drill file", "text/plain", Viewer.TEXT),
        t("kicad_pcb", Family.ELECTRONICS, "PCB", Glyph.CHIP, "KiCad board", "text/plain", Viewer.NONE),
        t("kicad_sch", Family.ELECTRONICS, "SCH", Glyph.CHIP, "KiCad schematic", "text/plain", Viewer.NONE),
        t("kicad_pro", Family.ELECTRONICS, "PRO", Glyph.CHIP, "KiCad project", "application/json", Viewer.TEXT),
        t("schdoc", Family.ELECTRONICS, "SCH", Glyph.CHIP, "Altium Designer schematic", "application/octet-stream", Viewer.NONE),
        t("pcbdoc", Family.ELECTRONICS, "PCB", Glyph.CHIP, "Altium Designer board", "application/octet-stream", Viewer.NONE),
        t("brd", Family.ELECTRONICS, "BRD", Glyph.CHIP, "Autodesk Eagle board", "application/octet-stream", Viewer.NONE),
        t("sch", Family.ELECTRONICS, "SCH", Glyph.CHIP, "Eagle or OrCAD schematic", "application/octet-stream", Viewer.NONE),
        t("asc", Family.ELECTRONICS, "ASC", Glyph.CHIP, "LTspice schematic", "text/plain", Viewer.TEXT),
        t("hex", Family.ELECTRONICS, "HEX", Glyph.FIRMWARE, "Firmware (Intel HEX)", "text/plain", Viewer.TEXT),
        t("bin", Family.ELECTRONICS, "BIN", Glyph.FIRMWARE, "Binary or firmware image", "application/octet-stream", Viewer.HEX),
        t("elf", Family.ELECTRONICS, "ELF", Glyph.FIRMWARE, "Compiled firmware", "application/x-elf", Viewer.HEX),
        t("step", Family.CAD, "STEP", Glyph.CUBE, "3D model (FreeCAD, SolidWorks)", "model/step", Viewer.NONE),
        t("stp", Family.CAD, "STEP", Glyph.CUBE, "3D model (FreeCAD, SolidWorks)", "model/step", Viewer.NONE),
        t("stl", Family.CAD, "STL", Glyph.CUBE, "3D print model", "model/stl", Viewer.NONE),
        t("sldprt", Family.CAD, "SLD", Glyph.CUBE, "SolidWorks part", "application/octet-stream", Viewer.NONE),
        t("dwg", Family.CAD, "DWG", Glyph.CAD, "AutoCAD drawing", "image/vnd.dwg", Viewer.NONE),
        t("dxf", Family.CAD, "DXF", Glyph.CAD, "CAD drawing exchange", "image/vnd.dxf", Viewer.TEXT),
        // Other
        t("vcf", Family.DATA, "VCF", Glyph.PERSON, "Contact card", "text/x-vcard", Viewer.TEXT),
        t("ics", Family.DATA, "ICS", Glyph.CALENDAR, "Calendar event", "text/calendar", Viewer.TEXT),
        t("ttf", Family.FONT, "TTF", Glyph.FONT, "Font", "font/ttf", Viewer.NONE),
        t("otf", Family.FONT, "OTF", Glyph.FONT, "Font", "font/otf", Viewer.NONE),
        t("eml", Family.WEB, "EML", Glyph.MAIL, "Email message", "message/rfc822", Viewer.TEXT),
        t("pem", Family.SYSTEM, "PEM", Glyph.KEY, "Certificate or key", "application/x-pem-file", Viewer.TEXT),
        t("p12", Family.SYSTEM, "P12", Glyph.KEY, "Certificate bundle", "application/x-pkcs12", Viewer.NONE),
        t("torrent", Family.SYSTEM, "TOR", Glyph.DOWNLOAD, "Torrent", "application/x-bittorrent", Viewer.NONE),
    )

    private val byExt: Map<String, FileType> = all.associateBy { it.extension }

    /** Every known type, once per extension, for the icon catalogue. */
    val known: Collection<FileType> get() = byExt.values

    fun extensionOf(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return ""
        return name.substring(dot + 1).lowercase()
    }

    fun of(name: String): FileType = byExt[extensionOf(name)] ?: UNKNOWN

    fun isImage(name: String) = of(name).family == Family.IMAGE && of(name).viewer == Viewer.IMAGE
    fun isVideo(name: String) = of(name).family == Family.VIDEO && of(name).viewer == Viewer.VIDEO
}
