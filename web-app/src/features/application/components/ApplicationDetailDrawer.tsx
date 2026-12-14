import { AlertCircle, KeyRound, LoaderCircle, Lock, LockOpen, Pencil, Save, X } from "lucide-react";
import { type ReactNode, useEffect, useMemo, useState } from "react";

import { Button, IconButton } from "@/components/ui/Button";
import { Drawer } from "@/components/ui/Overlay";
import { SearchInput } from "@/components/ui/SearchInput";

import { authorizationApi } from "../../authorization/services/authorization.api";
import type { PermissionResponse } from "../../authorization/types/authorization.types";
import { formatAccountDate } from "../../account/utils/account.utils";
import { applicationApi, describeApplicationError } from "../services/application.api";
import { ROLE_LABELS, type RoleKey } from "@/auth/roles";

import type { ApplicationResponse } from "../types/application.types";
import { BLOCKED_APPLICATION_PERMISSIONS, buildConnectionText } from "../utils/application.utils";
import type { ApplicationAction } from "./ApplicationActionDialog";
import { ApplicationStatusBadge, ApplicationTypeBadge, CopyValueButton } from "./ApplicationBadges";

function Row({ children, copyValue, label }: { children: ReactNode; copyValue?: string | null; label: string }) {
  return (
    <div className="grid grid-cols-[120px_minmax(0,1fr)] items-start gap-3 py-2">
      <dt className="pt-0.5 text-xs font-[900] text-[#697684]">{label}</dt>
      <dd className="flex min-w-0 items-start gap-1 text-sm font-semibold text-[#172317]">
        <span className="min-w-0 break-words">{children}</span>
        {copyValue ? <CopyValueButton value={copyValue} /> : null}
      </dd>
    </div>
  );
}

function Section({ action, children, title }: { action?: ReactNode; children: ReactNode; title: string }) {
  return (
    <section className="grid gap-1">
      <div className="flex items-center justify-between gap-2">
        <h3 className="text-[11px] font-black uppercase text-[#159734]">{title}</h3>
        {action}
      </div>
      <div className="rounded-xl border border-[#e8eef0] bg-white px-4">{children}</div>
    </section>
  );
}

/** Quyền gọi API HVTra của service account; quyền quản trị bị khóa, không chọn được. */
function PermissionEditor({ application }: { application: ApplicationResponse }) {
  const [catalog, setCatalog] = useState<PermissionResponse[] | null>(null);
  const [saved, setSaved] = useState<string[] | null>(null);
  const [selected, setSelected] = useState<Set<string>>(new Set());
  const [keyword, setKeyword] = useState("");
  const [loadError, setLoadError] = useState("");
  const [saveError, setSaveError] = useState("");
  const [saving, setSaving] = useState(false);
  const [savedNotice, setSavedNotice] = useState(false);

  useEffect(() => {
    let cancelled = false;
    Promise.all([authorizationApi.listPermissions(), applicationApi.permissions(application.id)])
      .then(([permissions, current]) => {
        if (cancelled) return;
        setCatalog(permissions);
        setSaved(current.permissions);
        setSelected(new Set(current.permissions));
      })
      .catch((cause: unknown) => {
        if (!cancelled) setLoadError(describeApplicationError(cause, "Không thể tải danh sách quyền."));
      });
    return () => {
      cancelled = true;
    };
  }, [application.id]);

  const visible = useMemo(() => {
    const needle = keyword.trim().toLowerCase();
    return (catalog ?? []).filter(
      (permission) =>
        !needle ||
        permission.name.includes(needle) ||
        permission.displayName.toLowerCase().includes(needle),
    );
  }, [catalog, keyword]);

  const dirty = saved !== null && (saved.length !== selected.size || saved.some((name) => !selected.has(name)));

  function toggle(name: string) {
    setSavedNotice(false);
    setSelected((current) => {
      const next = new Set(current);
      if (next.has(name)) next.delete(name);
      else next.add(name);
      return next;
    });
  }

  async function save() {
    setSaving(true);
    setSaveError("");
    try {
      const response = await applicationApi.updatePermissions(application.id, [...selected].sort());
      setSaved(response.permissions);
      setSelected(new Set(response.permissions));
      setSavedNotice(true);
    } catch (cause) {
      setSaveError(describeApplicationError(cause, "Không thể lưu quyền của phân hệ."));
    } finally {
      setSaving(false);
    }
  }

  if (!application.serviceAccount) {
    return (
      <p className="py-3 text-sm font-semibold text-[#697684]">
        Phân hệ này không có service account nên không gọi được API HVTra. Người dùng đăng nhập vào phân hệ vẫn dùng
        quyền của chính tài khoản HVTra của họ.
      </p>
    );
  }
  if (loadError) {
    return (
      <p className="py-3 text-xs font-bold text-red-700" role="alert">
        {loadError}
      </p>
    );
  }
  if (!catalog || !saved) {
    return (
      <p className="flex items-center gap-2 py-3 text-sm font-semibold text-[#697684]">
        <LoaderCircle className="animate-spin" size={16} aria-hidden="true" /> Đang tải quyền...
      </p>
    );
  }

  return (
    <div className="grid gap-3 py-3">
      <p className="text-xs font-semibold text-[#697684]">
        Phân hệ chỉ gọi được các API thuộc quyền được chọn. Không cấp được quyền quản trị tài khoản, vai trò, quyền.
      </p>
      <SearchInput onChange={setKeyword} placeholder="Tìm quyền..." value={keyword} />
      <div className="grid max-h-[280px] gap-1.5 overflow-y-auto pr-1">
        {visible.map((permission) => {
          const blocked = BLOCKED_APPLICATION_PERMISSIONS.includes(permission.name);
          const checked = selected.has(permission.name);
          return (
            <label
              className={`flex items-start gap-3 rounded-lg border px-3 py-2 ${
                checked ? "border-[#159734] bg-[#f4faf5]" : "border-[#e8eef0]"
              } ${blocked ? "cursor-not-allowed opacity-50" : "cursor-pointer hover:border-[#159734]"}`}
              key={permission.name}
              title={blocked ? "Quyền quản trị không cấp cho phân hệ" : permission.description}
            >
              <input
                checked={checked}
                className="mt-0.5 size-4 accent-[#159734]"
                disabled={blocked}
                onChange={() => toggle(permission.name)}
                type="checkbox"
              />
              <span className="grid gap-0.5">
                <span className="text-sm font-bold text-[#172317]">{permission.displayName}</span>
                <span className="font-mono text-[11px] text-[#697684]">{permission.name}</span>
              </span>
            </label>
          );
        })}
        {visible.length === 0 ? (
          <p className="py-2 text-sm font-semibold text-[#8793a1]">Không có quyền nào khớp.</p>
        ) : null}
      </div>
      {saveError ? (
        <div className="flex gap-2 rounded-lg border border-[#f1c8c1] bg-[#fff5f3] p-2.5 text-xs font-bold text-[#a43a2a]" role="alert">
          <AlertCircle className="shrink-0" size={14} aria-hidden="true" />
          {saveError}
        </div>
      ) : null}
      <div className="flex items-center justify-between gap-2">
        <span className="text-xs font-bold text-[#536078]" role="status">
          {savedNotice ? "Đã lưu quyền." : `Đã chọn ${selected.size} quyền`}
        </span>
        <Button disabled={!dirty || saving} onClick={() => void save()} size="sm" variant="primary">
          {saving ? <LoaderCircle className="animate-spin" size={14} aria-hidden="true" /> : <Save size={14} aria-hidden="true" />}
          {saving ? "Đang lưu..." : "Lưu quyền"}
        </Button>
      </div>
    </div>
  );
}

export function ApplicationDetailDrawer({
  application,
  escapeDisabled = false,
  onAction,
  onClose,
  onEdit,
}: {
  application: ApplicationResponse | null;
  /** true khi đang mở dialog phía trên: Esc chỉ đóng dialog. */
  escapeDisabled?: boolean;
  onAction: (application: ApplicationResponse, action: ApplicationAction) => void;
  onClose: () => void;
  onEdit: (application: ApplicationResponse) => void;
}) {
  if (!application) return null;
  const connection = application.connection;
  const active = application.status === "ACTIVE";
  const internal = application.type === "INTERNAL";
  const portal = application.portal;
  const portalRoles = portal.rolesEditable
    ? portal.roles.map((role) => ROLE_LABELS[role as RoleKey] ?? role).join(", ") || "Chưa gán (chỉ Quản trị hệ thống thấy)"
    : "Chỉ Quản trị hệ thống";

  return (
    <Drawer
      className="max-w-[560px]"
      closeOnEscape={!escapeDisabled}
      key={application.id}
      labelledBy="application-detail-title"
      onClose={onClose}
    >
      <header className="flex items-start justify-between gap-3 border-b border-[#e8eef0] bg-white px-5 py-4">
        <div className="grid min-w-0 gap-1.5">
          <p className="text-xs font-black uppercase text-[#159734]">Chi tiết phân hệ</p>
          <h2 className="break-words text-lg font-black text-[#172317]" id="application-detail-title">
            {application.name}
          </h2>
          <div className="flex flex-wrap items-center gap-2">
            <ApplicationStatusBadge status={application.status} />
            <ApplicationTypeBadge serviceAccount={application.serviceAccount} type={application.type} />
          </div>
        </div>
        <IconButton aria-label="Đóng" autoFocus onClick={onClose} size="md" variant="secondary">
          <X size={18} aria-hidden="true" />
        </IconButton>
      </header>

      <div className="grid flex-1 content-start gap-4 overflow-y-auto px-5 py-4">
        <Section title="Thông tin">
          <dl className="divide-y divide-[#edf0f4]">
            <Row copyValue={application.code} label={internal ? "Mã" : "Mã (client_id)"}>
              <span className="font-mono text-[13px]">{application.code}</span>
            </Row>
            <Row label="Mô tả">{application.description || "—"}</Row>
            {application.type === "WEB" ? (
              <Row label="Redirect URI">
                <span className="grid gap-0.5 font-mono text-[12px]">
                  {application.redirectUris.map((uri) => (
                    <span className="break-all" key={uri}>
                      {uri}
                    </span>
                  ))}
                </span>
              </Row>
            ) : null}
            {internal ? null : <Row label="Đổi secret">{formatAccountDate(application.secretRotatedAt)}</Row>}
            <Row label="Ngày tạo">{formatAccountDate(application.createdAt)}</Row>
          </dl>
        </Section>

        {application.type !== "SERVICE" ? (
          <Section title="Màn chọn phân hệ">
            <dl className="divide-y divide-[#edf0f4]">
              <Row label="Đường dẫn">
                <span className="break-all font-mono text-[12px]">{portal.homeUrl || "— (chưa hiện)"}</span>
              </Row>
              <Row label="Vai trò được vào">{portalRoles}</Row>
              <Row label="Hiển thị">{portal.showInPortal ? `Có · thứ tự ${portal.displayOrder}` : "Ẩn"}</Row>
            </dl>
          </Section>
        ) : null}

        {connection ? (
        <Section
          action={<CopyValueButton label="Sao chép thông tin kết nối" value={buildConnectionText(application)} />}
          title="Thông tin kết nối"
        >
          <dl className="divide-y divide-[#edf0f4]">
            <Row copyValue={connection.issuer} label="Issuer">
              <span className="break-all font-mono text-[12px]">{connection.issuer}</span>
            </Row>
            <Row copyValue={connection.jwksUrl} label="JWKS">
              <span className="break-all font-mono text-[12px]">{connection.jwksUrl}</span>
            </Row>
            <Row copyValue={connection.tokenUrl} label="Token">
              <span className="break-all font-mono text-[12px]">{connection.tokenUrl}</span>
            </Row>
            <Row label="Kiểm tra aud">
              <span className="font-mono text-[12px]">{connection.audience}</span>
            </Row>
          </dl>
        </Section>

        ) : null}

        {internal ? null : (
          <Section title="Quyền gọi API HVTra">
            <PermissionEditor application={application} />
          </Section>
        )}
      </div>

      <footer className="flex flex-wrap gap-2 border-t border-[#e8eef0] bg-white px-5 py-3">
        <Button className="flex-1" onClick={() => onEdit(application)}>
          <Pencil size={16} aria-hidden="true" />
          Chỉnh sửa
        </Button>
        {internal ? null : (
        <>
        <Button className="flex-1" onClick={() => onAction(application, "rotate-secret")}>
          <KeyRound size={16} aria-hidden="true" />
          Cấp secret mới
        </Button>
        <Button
          className="flex-1"
          onClick={() => onAction(application, "toggle-status")}
          variant={active ? "dangerOutline" : "primary"}
        >
          {active ? <Lock size={16} aria-hidden="true" /> : <LockOpen size={16} aria-hidden="true" />}
          {active ? "Tạm khóa" : "Kích hoạt"}
        </Button>
        </>
        )}
      </footer>
    </Drawer>
  );
}
