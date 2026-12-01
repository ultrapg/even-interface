import type {
  DeviceInfoModel,
  LauncherAppItem,
  LinkConnectionPhase,
  MenuItemSpec,
  PageLayout,
} from './protocol'

export const RESERVED_MENU_IDS = {
  LAUNCHER: 901,
  RECONNECT: 902,
  STOP_MIC: 903,
} as const

export const RESERVED_MENU_ITEMS: MenuItemSpec[] = [
  { itemId: RESERVED_MENU_IDS.LAUNCHER, itemName: 'Launcher' },
  { itemId: RESERVED_MENU_IDS.RECONNECT, itemName: 'Reconnect' },
  { itemId: RESERVED_MENU_IDS.STOP_MIC, itemName: 'Stop Mic' },
]

export interface LauncherViewState {
  phase: LinkConnectionPhase
  apps: LauncherAppItem[]
  activePackage: string | null
  micActive: boolean
  deviceInfo: DeviceInfoModel | null
  statusNote?: string
}

/**
 * Builds the minimalist native 576x288 Even G2 launcher page layout.
 * Follows Even Hub rules: max 12 containers, exactly 1 `isEventCapture: true`,
 * menu item labels <= 32 UTF-8 bytes, and list items <= 20 items / 64 chars.
 */
export function buildLauncherLayout(state: LauncherViewState): PageLayout {
  const linkBadge =
    state.phase === 'CONNECTED'
      ? 'CONNECTED'
      : state.phase === 'AUTHENTICATING'
        ? 'PAIRING'
        : state.phase === 'RECONNECTING'
          ? 'RECONNECTING'
          : 'WAITING'

  const batt = state.deviceInfo?.status.batteryLevel
  const battText = batt !== undefined ? `  BAT ${batt}%` : ''
  const micBadge = state.micActive ? '  [MIC ON]' : ''
  const headerText = `INTERFACE LINK  •  ${linkBadge}${battText}${micBadge}`

  const menuItems = mergeMenuItems([])

  if (state.phase !== 'CONNECTED') {
    const note = state.statusNote || 'Open Interface Connect on phone and confirm pairing token.'
    return {
      textContainers: [
        {
          containerId: 1,
          containerName: 'header',
          x: 0,
          y: 0,
          width: 576,
          height: 54,
          borderWidth: 1,
          borderColor: 8,
          borderRadius: 4,
          paddingLength: 6,
          content: headerText,
          textColor: 4,
          isEventCapture: false,
        },
        {
          containerId: 2,
          containerName: 'status',
          x: 0,
          y: 62,
          width: 576,
          height: 226,
          borderWidth: 0,
          paddingLength: 8,
          content: `${note}\n\nTap: Retry connection\nDouble-tap: Exit Interface Link`,
          textColor: 3,
          isEventCapture: true,
        },
      ],
      menuItems,
    }
  }

  const listLabels: string[] = []
  if (state.apps.length === 0) {
    listLabels.push('No authorized Android apps yet')
    listLabels.push('Device Status & Diagnostics')
  } else {
    for (const app of state.apps.slice(0, 19)) {
      const prefix = app.packageName === state.activePackage ? '● ' : '  '
      listLabels.push(`${prefix}${app.displayName}`.slice(0, 64))
    }
    listLabels.push('Device Status & Info')
  }

  return {
    textContainers: [
      {
        containerId: 1,
        containerName: 'header',
        x: 0,
        y: 0,
        width: 576,
        height: 48,
        borderWidth: 1,
        borderColor: 6,
        borderRadius: 4,
        paddingLength: 6,
        content: headerText,
        textColor: 4,
        isEventCapture: false,
      },
    ],
    listContainers: [
      {
        containerId: 2,
        containerName: 'applist',
        x: 0,
        y: 56,
        width: 576,
        height: 232,
        borderWidth: 0,
        paddingLength: 4,
        isEventCapture: true,
        itemContainer: {
          items: listLabels,
          itemWidth: 0,
          showSelectionBorder: true,
        },
      },
    ],
    menuItems,
  }
}

export function buildDeviceStatusOverlayLayout(state: LauncherViewState): PageLayout {
  const info = state.deviceInfo
  const model = info?.model ?? 'UNKNOWN'
  const sn = info?.serialNumber ? `****${info.serialNumber.slice(-4)}` : 'N/A'
  const batt = info?.status.batteryLevel !== undefined ? `${info.status.batteryLevel}%` : 'N/A'
  const wearing =
    info?.status.isWearing === undefined ? 'N/A' : info.status.isWearing ? 'Wearing' : 'Not wearing'
  const charging =
    info?.status.isCharging === undefined ? 'N/A' : info.status.isCharging ? 'Charging' : 'On battery'

  const content = [
    'INTERFACE LINK — DEVICE STATUS',
    `Model: ${model}   SN: ${sn}`,
    `Battery: ${batt} (${charging})`,
    `Wearing: ${wearing}`,
    `Authorized apps: ${state.apps.length}`,
    `Mic active: ${state.micActive ? 'YES' : 'NO'}`,
    '',
    'Tap or use menu -> Launcher to return.',
  ].join('\n')

  return {
    textContainers: [
      {
        containerId: 1,
        containerName: 'devinfo',
        x: 0,
        y: 0,
        width: 576,
        height: 288,
        borderWidth: 1,
        borderColor: 10,
        borderRadius: 6,
        paddingLength: 10,
        content,
        textColor: 4,
        isEventCapture: true,
      },
    ],
    menuItems: mergeMenuItems([]),
  }
}

/**
 * Merges app-provided contextual menu items with reserved Interface Link escape items
 * (`Launcher`, `Reconnect`, `Stop Mic`) while obeying the 10-item firmware cap.
 */
export function mergeMenuItems(appMenuItems: MenuItemSpec[] = []): MenuItemSpec[] {
  const reservedIds = new Set<number>(RESERVED_MENU_ITEMS.map((m) => m.itemId))
  const filteredApp = appMenuItems
    .filter((m) => m.itemId > 0 && !reservedIds.has(m.itemId))
    .slice(0, 10 - RESERVED_MENU_ITEMS.length)
  return [...filteredApp, ...RESERVED_MENU_ITEMS]
}
