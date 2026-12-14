import {
  BarChart3,
  Boxes,
  Briefcase,
  Building2,
  Calculator,
  CalendarCheck,
  ClipboardList,
  Cpu,
  Factory,
  FileSignature,
  FileText,
  Gauge,
  Landmark,
  LayoutGrid,
  Megaphone,
  Network,
  Package,
  Ruler,
  Settings,
  ShoppingCart,
  Store,
  Truck,
  Users,
  Wallet,
} from "lucide-react";
import type { LucideIcon } from "lucide-react";

/**
 * Icon và màu của ô phân hệ. Khóa phải khớp `PortalPresets` của Identity-Service (backend từ chối khóa lạ).
 */
export const APPLICATION_ICONS: Record<string, { icon: LucideIcon; label: string }> = {
  "layout-grid": { icon: LayoutGrid, label: "Mặc định" },
  settings: { icon: Settings, label: "Cài đặt" },
  store: { icon: Store, label: "Cửa hàng" },
  landmark: { icon: Landmark, label: "Tài chính" },
  "calendar-check": { icon: CalendarCheck, label: "Lịch" },
  briefcase: { icon: Briefcase, label: "Công việc" },
  "file-signature": { icon: FileSignature, label: "Hợp đồng" },
  gauge: { icon: Gauge, label: "Đo lường" },
  ruler: { icon: Ruler, label: "Định mức" },
  users: { icon: Users, label: "Nhân sự" },
  cpu: { icon: Cpu, label: "Thiết bị" },
  boxes: { icon: Boxes, label: "Kho" },
  building: { icon: Building2, label: "Toà nhà" },
  "clipboard-list": { icon: ClipboardList, label: "Danh mục" },
  network: { icon: Network, label: "Kết nối" },
  "file-text": { icon: FileText, label: "Văn bản" },
  wallet: { icon: Wallet, label: "Ví" },
  calculator: { icon: Calculator, label: "Kế toán" },
  truck: { icon: Truck, label: "Vận chuyển" },
  "chart-column": { icon: BarChart3, label: "Báo cáo" },
  "shopping-cart": { icon: ShoppingCart, label: "Bán hàng" },
  package: { icon: Package, label: "Hàng hoá" },
  factory: { icon: Factory, label: "Sản xuất" },
  megaphone: { icon: Megaphone, label: "Marketing" },
};

/** Nền gradient + bóng của icon tròn, theo bảng màu preset. */
export const APPLICATION_COLORS: Record<string, { label: string; className: string }> = {
  red: { label: "Đỏ", className: "bg-[linear-gradient(135deg,#ef5350,#c62828)] shadow-[0_8px_18px_rgba(198,40,40,0.3)]" },
  orange: { label: "Cam", className: "bg-[linear-gradient(135deg,#fb923c,#ea580c)] shadow-[0_8px_18px_rgba(234,88,12,0.3)]" },
  amber: { label: "Vàng", className: "bg-[linear-gradient(135deg,#fbbf24,#d97706)] shadow-[0_8px_18px_rgba(217,119,6,0.3)]" },
  green: { label: "Xanh lá", className: "bg-[linear-gradient(135deg,#4ade80,#159734)] shadow-[0_8px_18px_rgba(21,151,52,0.3)]" },
  teal: { label: "Xanh ngọc", className: "bg-[linear-gradient(135deg,#2dd4bf,#0f9488)] shadow-[0_8px_18px_rgba(15,148,136,0.3)]" },
  cyan: { label: "Xanh lơ", className: "bg-[linear-gradient(135deg,#38bdf8,#0891b2)] shadow-[0_8px_18px_rgba(8,145,178,0.3)]" },
  blue: { label: "Xanh dương", className: "bg-[linear-gradient(135deg,#60a5fa,#2563eb)] shadow-[0_8px_18px_rgba(37,99,235,0.3)]" },
  indigo: { label: "Chàm", className: "bg-[linear-gradient(135deg,#818cf8,#4f46e5)] shadow-[0_8px_18px_rgba(79,70,229,0.3)]" },
  purple: { label: "Tím", className: "bg-[linear-gradient(135deg,#c084fc,#9333ea)] shadow-[0_8px_18px_rgba(147,51,234,0.3)]" },
  pink: { label: "Hồng", className: "bg-[linear-gradient(135deg,#f472b6,#db2777)] shadow-[0_8px_18px_rgba(219,39,119,0.3)]" },
  slate: { label: "Xám", className: "bg-[linear-gradient(135deg,#94a3b8,#475569)] shadow-[0_8px_18px_rgba(71,85,105,0.3)]" },
};

export const DEFAULT_APPLICATION_ICON = "layout-grid";
export const DEFAULT_APPLICATION_COLOR = "red";

export function applicationIcon(key: string | null | undefined): LucideIcon {
  return APPLICATION_ICONS[key ?? ""]?.icon ?? LayoutGrid;
}

export function applicationColorClass(key: string | null | undefined): string {
  return (APPLICATION_COLORS[key ?? ""] ?? APPLICATION_COLORS[DEFAULT_APPLICATION_COLOR]).className;
}

export type PortalTarget =
  | { kind: "internal"; path: string }
  | { kind: "external"; url: string }
  | { kind: "invalid" };

/**
 * Cách mở một phân hệ: đường dẫn trong HVTra (bắt đầu bằng một dấu "/", không phải "//" hay "/" + dấu gạch ngược) thì điều hướng nội bộ; URL http(s)
 * thì chuyển trang; còn lại (javascript:, data:...) bỏ qua dù backend đã chặn.
 */
export function resolvePortalTarget(url: string | null | undefined): PortalTarget {
  const value = url?.trim() ?? "";
  if (value.startsWith("/")) {
    return value.startsWith("//") || value.startsWith("/\\") ? { kind: "invalid" } : { kind: "internal", path: value };
  }
  try {
    const parsed = new URL(value);
    return parsed.protocol === "https:" || parsed.protocol === "http:"
      ? { kind: "external", url: parsed.href }
      : { kind: "invalid" };
  } catch {
    return { kind: "invalid" };
  }
}

/** Bỏ dấu tiếng Việt để tìm "ke toan" ra "Kế toán". */
export function normalizeSearchText(value: string): string {
  return value.normalize("NFD").replace(/[\u0300-\u036f]/g, "").replace(/đ/g, "d").replace(/Đ/g, "D").toLowerCase();
}

export function filterPortalApplications<T extends { name: string; code: string }>(
  applications: readonly T[],
  keyword: string,
): T[] {
  const needle = normalizeSearchText(keyword.trim());
  return needle
    ? applications.filter((app) => normalizeSearchText(`${app.name} ${app.code}`).includes(needle))
    : [...applications];
}
