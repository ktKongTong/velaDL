package dev.koft.veladl.cast

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pure-JVM XML helpers for UPnP AV / DLNA device descriptions, DIDL-Lite metadata,
 * and SOAP envelopes. Uses DTD-disabled DOM parsing to avoid XXE risks and stay
 * identical between Android runtime and JVM unit tests.
 */
object DlnaXml {

    const val AV_TRANSPORT_TYPE = "urn:schemas-upnp-org:service:AVTransport:1"
    const val RENDERING_CONTROL_TYPE = "urn:schemas-upnp-org:service:RenderingControl:1"

    fun escapeXml(value: String): String = buildString(value.length + 16) {
        for (ch in value) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    fun formatDlnaTime(positionMs: Long): String {
        val totalSeconds = (positionMs / 1_000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return "%02d:%02d:%02d".format(java.util.Locale.US, hours, minutes, seconds)
    }

    fun parseDlnaTimeMs(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val trimmed = raw.trim()
        if (trimmed.equals("NOT_IMPLEMENTED", ignoreCase = true) || trimmed == "--:--:--") return 0L
        val parts = trimmed.split(':')
        if (parts.size != 3) return 0L
        val hours = parts[0].trim().toLongOrNull() ?: return 0L
        val minutes = parts[1].trim().toLongOrNull() ?: return 0L
        val secPart = parts[2].trim()
        val secondsDouble = secPart.toDoubleOrNull() ?: return 0L
        if (hours < 0 || minutes < 0 || secondsDouble < 0) return 0L
        return ((hours * 3_600L + minutes * 60L) * 1_000L) + (secondsDouble * 1_000.0).toLong()
    }

    fun buildDidlLite(
        title: String,
        mediaUrl: String,
        mimeType: String,
        subtitle: CastSubtitle? = null,
        sizeBytes: Long = 0L,
    ): String {
        val safeTitle = escapeXml(title.ifBlank { "Video" })
        val safeMediaUrl = escapeXml(mediaUrl)
        val effectiveMime = mimeType.ifBlank { "video/mp4" }
        val sizeAttr = if (sizeBytes > 0L) " size=\"$sizeBytes\"" else ""
        val dlnaFeatures =
            "DLNA.ORG_OP=01;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
        val protocolInfo = escapeXml("http-get:*:$effectiveMime:$dlnaFeatures")

        val subtitleXml = if (subtitle != null && subtitle.url.isNotBlank()) {
            val safeSubUrl = escapeXml(subtitle.url)
            val safeSubMime = escapeXml(subtitle.mimeType.ifBlank { "text/srt" })
            val safeSubExt = escapeXml(subtitle.extension.ifBlank { "srt" }.lowercase())
            buildString {
                append("""<res protocolInfo="http-get:*:$safeSubMime:*">$safeSubUrl</res>""")
                append("""<sec:CaptionInfoEx sec:type="$safeSubExt">$safeSubUrl</sec:CaptionInfoEx>""")
                append("""<sec:CaptionInfo sec:type="$safeSubExt">$safeSubUrl</sec:CaptionInfo>""")
            }
        } else {
            ""
        }

        val secNs = if (subtitleXml.isNotEmpty()) """ xmlns:sec="http://www.sec.co.kr/dlna"""" else ""
        return buildString {
            append("""<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" """)
            append("""xmlns:dc="http://purl.org/dc/elements/1.1/" """)
            append("""xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"$secNs>""")
            append("""<item id="0" parentID="-1" restricted="1">""")
            append("""<dc:title>$safeTitle</dc:title>""")
            append("""<upnp:class>object.item.videoItem</upnp:class>""")
            append("""<res protocolInfo="$protocolInfo"$sizeAttr>$safeMediaUrl</res>""")
            append(subtitleXml)
            append("""</item></DIDL-Lite>""")
        }
    }

    fun buildSoapEnvelope(
        serviceType: String,
        action: String,
        bodyXml: String,
    ): String = buildString {
        append("""<?xml version="1.0" encoding="utf-8"?>""")
        append("""<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" """)
        append("""s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">""")
        append("""<s:Body>""")
        append("""<u:$action xmlns:u="${escapeXml(serviceType)}">""")
        append(bodyXml)
        append("""</u:$action>""")
        append("""</s:Body></s:Envelope>""")
    }

    fun parseDeviceDescription(xml: String, locationUrl: String): CastDevice? {
        val doc = parseXmlDocument(xml) ?: return null
        val root = doc.documentElement ?: return null

        val urlBase = findFirstText(root, "URLBase")?.takeIf { it.isNotBlank() } ?: locationUrl
        val deviceEl = findFirstElement(root, "device") ?: return null

        val friendlyName = findDirectChildText(deviceEl, "friendlyName")
            ?.takeIf { it.isNotBlank() }
            ?: findFirstText(deviceEl, "friendlyName")
            ?.takeIf { it.isNotBlank() }
            ?: return null
        val udn = findDirectChildText(deviceEl, "UDN")
            ?.takeIf { it.isNotBlank() }
            ?: locationUrl
        val manufacturer = findDirectChildText(deviceEl, "manufacturer")?.takeIf { it.isNotBlank() }
        val modelName = findDirectChildText(deviceEl, "modelName")?.takeIf { it.isNotBlank() }

        var avTransportUrl: String? = null
        var avTransportType = AV_TRANSPORT_TYPE
        var renderingControlUrl: String? = null
        var renderingControlType = RENDERING_CONTROL_TYPE

        val services = deviceEl.getElementsByTagNameNS("*", "service")
        val fallbackServices = if (services.length == 0) deviceEl.getElementsByTagName("service") else services
        for (i in 0 until fallbackServices.length) {
            val svc = fallbackServices.item(i) as? Element ?: continue
            val type = findDirectChildText(svc, "serviceType")?.trim().orEmpty()
            val control = findDirectChildText(svc, "controlURL")?.trim().orEmpty()
            if (control.isEmpty()) continue
            val resolved = resolveControlUrl(urlBase, control)
            when {
                type.contains("AVTransport", ignoreCase = true) -> {
                    avTransportUrl = resolved
                    avTransportType = type
                }
                type.contains("RenderingControl", ignoreCase = true) -> {
                    renderingControlUrl = resolved
                    renderingControlType = type
                }
            }
        }

        val requiredAvUrl = avTransportUrl ?: return null
        val host = runCatching { URI(locationUrl).host.orEmpty() }.getOrDefault("")
        return CastDevice(
            id = udn,
            friendlyName = friendlyName.trim(),
            host = host,
            location = locationUrl,
            avTransportControlUrl = requiredAvUrl,
            avTransportServiceType = avTransportType,
            renderingControlUrl = renderingControlUrl,
            renderingControlServiceType = renderingControlType,
            manufacturer = manufacturer,
            modelName = modelName,
        )
    }

    fun parseXmlTagValue(xml: String, localName: String): String? {
        val doc = parseXmlDocument(xml) ?: return null
        return findFirstText(doc.documentElement, localName)
    }

    fun parseSoapError(xml: String): String? {
        val doc = parseXmlDocument(xml) ?: return null
        val root = doc.documentElement ?: return null
        val code = findFirstText(root, "errorCode")?.trim()
        val desc = findFirstText(root, "errorDescription")?.trim()
            ?: findFirstText(root, "faultstring")?.trim()
        return when {
            !desc.isNullOrBlank() && !code.isNullOrBlank() -> "$desc ($code)"
            !desc.isNullOrBlank() -> desc
            !code.isNullOrBlank() -> "UPnP 错误 $code"
            else -> null
        }
    }

    fun resolveControlUrl(baseUrl: String, controlPath: String): String {
        val trimmed = controlPath.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        return runCatching { URI(baseUrl).resolve(trimmed).toString() }.getOrElse {
            val base = baseUrl.trimEnd('/')
            val path = if (trimmed.startsWith('/')) trimmed else "/$trimmed"
            "$base$path"
        }
    }

    private fun parseXmlDocument(xml: String): Document? {
        val cleaned = xml.trimStart('\uFEFF')
        return parseXmlWithMode(cleaned, namespaceAware = true)
            ?: parseXmlWithMode(cleaned, namespaceAware = false)
    }

    private fun parseXmlWithMode(xml: String, namespaceAware: Boolean): Document? = runCatching {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = namespaceAware
            isExpandEntityReferences = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        val builder = factory.newDocumentBuilder()
        builder.parse(InputSource(StringReader(xml)))
    }.getOrNull()

    private fun findFirstElement(parent: Element, localName: String): Element? {
        val nsList = runCatching { parent.getElementsByTagNameNS("*", localName) }.getOrNull()
        if (nsList != null && nsList.length > 0) return nsList.item(0) as? Element
        val list = parent.getElementsByTagName(localName)
        if (list.length > 0) return list.item(0) as? Element
        val all = parent.getElementsByTagName("*")
        for (i in 0 until all.length) {
            val el = all.item(i) as? Element ?: continue
            val name = el.localName ?: el.tagName.substringAfter(':')
            if (name == localName) return el
        }
        return null
    }

    private fun findFirstText(parent: Element, localName: String): String? =
        findFirstElement(parent, localName)?.textContent?.trim()

    private fun findDirectChildText(parent: Element, localName: String): String? {
        var child: Node? = parent.firstChild
        while (child != null) {
            if (child is Element) {
                val nodeName = child.localName ?: child.tagName.substringAfter(':')
                if (nodeName == localName) {
                    return child.textContent?.trim()
                }
            }
            child = child.nextSibling
        }
        return null
    }
}
