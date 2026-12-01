package com.eveninterface.protocol

import kotlinx.serialization.Serializable
import java.nio.charset.StandardCharsets

/**
 * Scrollable/selectable list item properties matching Even Hub `ListItemContainerProperty`.
 */
@Serializable
data class ListItemSpec(
    val items: List<String>,
    val itemWidth: Int = 0,
    val showSelectionBorder: Boolean = true,
) {
    init {
        require(items.isNotEmpty() && items.size <= 20) {
            "List items count must be between 1 and 20 (got ${items.size})"
        }
        items.forEachIndexed { idx, label ->
            require(label.length <= 64) {
                "List item $idx exceeds 64 character limit (got ${label.length})"
            }
        }
    }
}

/**
 * Text container specification matching Even Hub `TextContainerProperty`.
 */
@Serializable
data class TextContainerSpec(
    val containerId: Int,
    val containerName: String,
    val x: Int = 0,
    val y: Int = 0,
    val width: Int = 576,
    val height: Int = 288,
    val content: String,
    val borderWidth: Int = 0,
    val borderColor: Int = 15,
    val borderRadius: Int = 0,
    val paddingLength: Int = 4,
    val textColor: Int? = null,
    val isEventCapture: Boolean = false,
    val zOrderIndex: Int? = null,
)

/**
 * List container specification matching Even Hub `ListContainerProperty`.
 */
@Serializable
data class ListContainerSpec(
    val containerId: Int,
    val containerName: String,
    val x: Int = 0,
    val y: Int = 0,
    val width: Int = 576,
    val height: Int = 288,
    val borderWidth: Int = 0,
    val borderColor: Int = 15,
    val borderRadius: Int = 0,
    val paddingLength: Int = 4,
    val isEventCapture: Boolean = true,
    val zOrderIndex: Int? = null,
    val itemContainer: ListItemSpec,
)

/**
 * Image container placeholder matching Even Hub `ImageContainerProperty`.
 */
@Serializable
data class ImageContainerSpec(
    val containerId: Int,
    val containerName: String,
    val x: Int = 0,
    val y: Int = 0,
    val width: Int = 160,
    val height: Int = 80,
    val zOrderIndex: Int? = null,
)

/**
 * Contextual menu action item matching Even Hub `MenuItemProperty` (SDK 0.0.14+).
 */
@Serializable
data class MenuItemSpec(
    val itemId: Int,
    val itemName: String,
)

/**
 * Complete glasses page layout sent to `display.renderPage`.
 */
@Serializable
data class PageLayout(
    val textContainers: List<TextContainerSpec> = emptyList(),
    val listContainers: List<ListContainerSpec> = emptyList(),
    val imageContainers: List<ImageContainerSpec> = emptyList(),
    val menuItems: List<MenuItemSpec> = emptyList(),
)

/**
 * In-place flicker-free text update payload matching Even Hub `TextContainerUpgrade`.
 */
@Serializable
data class TextUpgradeSpec(
    val containerId: Int,
    val containerName: String,
    val content: String,
    val contentOffset: Int = 0,
    val contentLength: Int = 0,
    val textColor: Int? = null,
)

/**
 * Supported encodings for binary image frames.
 */
@Serializable
enum class ImageEncoding(val wireCode: Byte) {
    /** Raw 4-bit packed greyscale or 8-bit greyscale / PNG bytes accepted by Even Hub SDK. */
    AUTO(0),
    GRAY4_PACKED(1),
    GRAY8(2),
    PNG(3),
    ;

    companion object {
        fun fromWireCode(code: Byte): ImageEncoding =
            entries.firstOrNull { it.wireCode == code } ?: AUTO
    }
}

/**
 * Validates [PageLayout] against Even Hub G2 firmware/SDK constraints before sending over IPC/WS.
 */
object PageLayoutValidator {
    const val CANVAS_WIDTH = 576
    const val CANVAS_HEIGHT = 288
    const val MAX_TOTAL_CONTAINERS = 12
    const val MAX_TEXT_LIST_CONTAINERS = 8
    const val MAX_IMAGE_CONTAINERS = 4
    const val MAX_CONTAINER_NAME_LENGTH = 16
    const val MAX_CREATE_TEXT_LENGTH = 1000
    const val MAX_UPGRADE_TEXT_LENGTH = 2000
    const val MAX_MENU_ITEMS = 10
    const val MAX_MENU_NAME_UTF8_BYTES = 32

    fun validate(layout: PageLayout): String? {
        val total = layout.textContainers.size + layout.listContainers.size + layout.imageContainers.size
        if (total !in 1..MAX_TOTAL_CONTAINERS) {
            return "Total containers must be 1..$MAX_TOTAL_CONTAINERS (got $total)"
        }
        val textListCount = layout.textContainers.size + layout.listContainers.size
        if (textListCount > MAX_TEXT_LIST_CONTAINERS) {
            return "Text + List containers cannot exceed $MAX_TEXT_LIST_CONTAINERS (got $textListCount)"
        }
        if (layout.imageContainers.size > MAX_IMAGE_CONTAINERS) {
            return "Image containers cannot exceed $MAX_IMAGE_CONTAINERS (got ${layout.imageContainers.size})"
        }

        val ids = mutableSetOf<Int>()
        val names = mutableSetOf<String>()
        var eventCaptureCount = 0
        val zOrders = mutableListOf<Int?>()

        for (t in layout.textContainers) {
            if (!ids.add(t.containerId)) return "Duplicate containerId: ${t.containerId}"
            if (t.containerName.isBlank() || t.containerName.length > MAX_CONTAINER_NAME_LENGTH) {
                return "Invalid containerName '${t.containerName}' (must be 1..$MAX_CONTAINER_NAME_LENGTH chars)"
            }
            if (!names.add(t.containerName)) return "Duplicate containerName: ${t.containerName}"
            if (t.x !in 0..CANVAS_WIDTH || t.y !in 0..CANVAS_HEIGHT) return "Text container '${t.containerName}' origin out of bounds"
            if (t.width !in 1..CANVAS_WIDTH || t.height !in 1..CANVAS_HEIGHT) return "Text container '${t.containerName}' dimensions out of bounds"
            if (t.borderWidth !in 0..5 || t.borderColor !in 0..15 || t.borderRadius !in 0..10 || t.paddingLength !in 0..32) {
                return "Text container '${t.containerName}' border/padding out of range"
            }
            if (t.textColor != null && t.textColor !in 0..4) {
                return "Text container '${t.containerName}' textColor must be 0..4"
            }
            if (t.content.length > MAX_CREATE_TEXT_LENGTH) {
                return "Text container '${t.containerName}' content exceeds $MAX_CREATE_TEXT_LENGTH chars"
            }
            if (t.isEventCapture) eventCaptureCount++
            zOrders.add(t.zOrderIndex)
        }

        for (l in layout.listContainers) {
            if (!ids.add(l.containerId)) return "Duplicate containerId: ${l.containerId}"
            if (l.containerName.isBlank() || l.containerName.length > MAX_CONTAINER_NAME_LENGTH) {
                return "Invalid containerName '${l.containerName}'"
            }
            if (!names.add(l.containerName)) return "Duplicate containerName: ${l.containerName}"
            if (l.x !in 0..CANVAS_WIDTH || l.y !in 0..CANVAS_HEIGHT) return "List container '${l.containerName}' origin out of bounds"
            if (l.width !in 1..CANVAS_WIDTH || l.height !in 1..CANVAS_HEIGHT) return "List container '${l.containerName}' dimensions out of bounds"
            if (l.borderWidth !in 0..5 || l.borderColor !in 0..15 || l.borderRadius !in 0..10 || l.paddingLength !in 0..32) {
                return "List container '${l.containerName}' border/padding out of range"
            }
            if (l.isEventCapture) eventCaptureCount++
            zOrders.add(l.zOrderIndex)
        }

        for (i in layout.imageContainers) {
            if (!ids.add(i.containerId)) return "Duplicate containerId: ${i.containerId}"
            if (i.containerName.isBlank() || i.containerName.length > MAX_CONTAINER_NAME_LENGTH) {
                return "Invalid containerName '${i.containerName}'"
            }
            if (!names.add(i.containerName)) return "Duplicate containerName: ${i.containerName}"
            if (i.x !in 0..CANVAS_WIDTH || i.y !in 0..CANVAS_HEIGHT) return "Image container '${i.containerName}' origin out of bounds"
            if (i.width !in 20..288 || i.height !in 20..144) {
                return "Image container '${i.containerName}' size must be 20..288 x 20..144 (got ${i.width}x${i.height})"
            }
            zOrders.add(i.zOrderIndex)
        }

        if (eventCaptureCount != 1) {
            return "Exactly one container must have isEventCapture=true (got $eventCaptureCount)"
        }

        val nonNullZ = zOrders.filterNotNull()
        if (nonNullZ.isNotEmpty()) {
            if (nonNullZ.size != zOrders.size) {
                return "zOrderIndex is all-or-nothing per page: either all containers set it or none do"
            }
            if (nonNullZ.toSet().size != nonNullZ.size) {
                return "zOrderIndex values must be unique per page"
            }
        }

        if (layout.menuItems.size > MAX_MENU_ITEMS) {
            return "Contextual menu supports at most $MAX_MENU_ITEMS items (got ${layout.menuItems.size})"
        }
        val menuIds = mutableSetOf<Int>()
        for (m in layout.menuItems) {
            if (m.itemId <= 0) return "Menu itemId must be > 0 (got ${m.itemId})"
            if (!menuIds.add(m.itemId)) return "Duplicate menu itemId: ${m.itemId}"
            val utf8Len = m.itemName.toByteArray(StandardCharsets.UTF_8).size
            if (utf8Len == 0 || utf8Len > MAX_MENU_NAME_UTF8_BYTES) {
                return "Menu itemName '${m.itemName}' must be 1..$MAX_MENU_NAME_UTF8_BYTES UTF-8 bytes"
            }
        }

        return null
    }

    fun validateTextUpgrade(spec: TextUpgradeSpec): String? {
        if (spec.containerName.isBlank() || spec.containerName.length > MAX_CONTAINER_NAME_LENGTH) {
            return "Invalid containerName '${spec.containerName}'"
        }
        if (spec.content.length > MAX_UPGRADE_TEXT_LENGTH) {
            return "Text upgrade content exceeds $MAX_UPGRADE_TEXT_LENGTH chars"
        }
        if (spec.textColor != null && spec.textColor !in 0..4) {
            return "textColor must be 0..4"
        }
        return null
    }
}
