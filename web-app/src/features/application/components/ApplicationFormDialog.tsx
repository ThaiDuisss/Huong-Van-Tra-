import { AlertCircle, LoaderCircle } from "lucide-react";
import { type FormEvent, useState } from "react";

import { Button } from "@/components/ui/Button";
import { DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Field, TextArea, TextInput } from "@/components/ui/Field";
import { ROLE_LABELS, type RoleKey } from "@/auth/roles";

import {
  APPLICATION_COLORS,
  APPLICATION_ICONS,
  DEFAULT_APPLICATION_COLOR,
  DEFAULT_APPLICATION_ICON,
  applicationColorClass,
} from "../../portal/application-appearance";
import { ApplicationIcon } from "../../portal/ApplicationIcon";
import { applicationApi, describeApplicationError } from "../services/application.api";
import type { ApplicationResponse, ApplicationSecretResponse, ApplicationType } from "../types/application.types";
import {
  APPLICATION_TYPE_OPTIONS,
  normalizeApplicationCode,
  parseRedirectUris,
  validateApplicationForm,
  validateHomeUrl,
} from "../utils/application.utils";

/** Vai trò gán được cho phân hệ: mọi vai trò trừ SUPER_ADMIN (luôn thấy mọi phân hệ). */
const PORTAL_ROLE_OPTIONS = (Object.keys(ROLE_LABELS) as RoleKey[]).filter((role) => role !== "SUPER_ADMIN");

interface ApplicationDraft {
  code: string;
  name: string;
  description: string;
  type: ApplicationType;
  serviceAccount: boolean;
  redirectUris: string;
  homeUrl: string;
  icon: string;
  color: string;
  displayOrder: string;
  showInPortal: boolean;
  roles: string[];
}

/**
 * Tạo mới (không truyền `application`, trả về secret qua `onCreated`) hoặc sửa tên/mô tả/redirect URI
 * (truyền `application`, trả về qua `onUpdated`). Mã và loại phân hệ không đổi được sau khi tạo.
 */
export function ApplicationFormDialog({
  application,
  onCancel,
  onCreated,
  onUpdated,
}: {
  application?: ApplicationResponse;
  onCancel: () => void;
  onCreated?: (result: ApplicationSecretResponse) => void;
  onUpdated?: (application: ApplicationResponse) => void;
}) {
  const isEdit = Boolean(application);
  const [draft, setDraft] = useState<ApplicationDraft>(() => ({
    code: application?.code ?? "",
    name: application?.name ?? "",
    description: application?.description ?? "",
    type: application?.type ?? "SERVICE",
    serviceAccount: application?.serviceAccount ?? false,
    redirectUris: application?.redirectUris.join("\n") ?? "",
    homeUrl: application?.portal.homeUrl ?? "",
    icon: application?.portal.icon ?? DEFAULT_APPLICATION_ICON,
    color: application?.portal.color ?? DEFAULT_APPLICATION_COLOR,
    displayOrder: String(application?.portal.displayOrder ?? 0),
    showInPortal: application?.portal.showInPortal ?? true,
    roles: application?.portal.roles ?? [],
  }));
  const internal = draft.type === "INTERNAL";
  const hasPortal = draft.type !== "SERVICE";
  const rolesEditable = application?.portal.rolesEditable ?? true;
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState("");

  function update<K extends keyof ApplicationDraft>(key: K, value: ApplicationDraft[K]) {
    setDraft((current) => ({ ...current, [key]: value }));
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const redirectUris = draft.type === "WEB" ? parseRedirectUris(draft.redirectUris) : [];
    const validationError = validateApplicationForm({
      ...(isEdit ? {} : { code: draft.code }),
      name: draft.name,
      type: draft.type,
      redirectUris,
    });
    const portalError = hasPortal ? validateHomeUrl(draft.homeUrl, internal) : null;
    const displayOrder = Number.parseInt(draft.displayOrder, 10);
    if (validationError || portalError) {
      setError(validationError ?? portalError ?? "");
      return;
    }
    if (hasPortal && (!Number.isInteger(displayOrder) || displayOrder < 0 || displayOrder > 9999)) {
      setError("Thứ tự hiển thị là số nguyên từ 0 đến 9999.");
      return;
    }
    const portal = hasPortal
      ? {
          homeUrl: draft.homeUrl.trim() || null,
          icon: draft.icon,
          color: draft.color,
          displayOrder,
          showInPortal: draft.showInPortal,
          roles: rolesEditable ? draft.roles : [],
        }
      : undefined;

    setSubmitting(true);
    setError("");
    const description = draft.description.trim() || null;
    try {
      if (application) {
        onUpdated?.(
          await applicationApi.update(application.id, { name: draft.name.trim(), description, redirectUris, portal }),
        );
      } else {
        onCreated?.(
          await applicationApi.create({
            code: normalizeApplicationCode(draft.code),
            name: draft.name.trim(),
            description,
            type: draft.type,
            serviceAccount: draft.type === "SERVICE" || draft.serviceAccount,
            redirectUris,
            portal,
          }),
        );
      }
    } catch (submitError) {
      setError(describeApplicationError(submitError, "Không thể lưu phân hệ. Vui lòng thử lại."));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <DialogContent className="w-[min(760px,calc(100vw-32px))]">
      <DialogHeader>
        <DialogTitle>{isEdit ? "Chỉnh sửa phân hệ" : "Đăng ký phân hệ"}</DialogTitle>
        <DialogDescription>
          {application
            ? internal
              ? `Phân hệ nội bộ ${application.code}: chỉ sửa được tên, mô tả và cách hiển thị.`
              : `Cập nhật thông tin của phân hệ ${application.code}. Mã và loại phân hệ không thể thay đổi.`
            : "Hệ thống tự tạo thông tin đăng nhập cho phân hệ. Client secret chỉ hiển thị một lần sau khi tạo."}
        </DialogDescription>
      </DialogHeader>

      <form noValidate onSubmit={(event) => void submit(event)}>
        <div className="grid max-h-[68vh] grid-cols-2 gap-x-5 gap-y-5 overflow-y-auto p-6 max-sm:grid-cols-1">
          <Field
            hint={
              isEdit
                ? "Mã phân hệ (client_id) không thể thay đổi."
                : "3–50 ký tự: chữ thường, số, dấu gạch ngang. Không dùng tiền tố hvtra- hoặc hậu tố -service."
            }
            label="Mã phân hệ"
            required={!isEdit}
          >
            <TextInput
              autoCapitalize="none"
              autoComplete="off"
              autoFocus={!isEdit}
              disabled={isEdit}
              maxLength={50}
              onChange={(event) => update("code", event.target.value)}
              placeholder="vd: ke-toan"
              spellCheck={false}
              value={draft.code}
            />
          </Field>

          <Field label="Tên phân hệ" required>
            <TextInput
              autoFocus={isEdit}
              maxLength={255}
              onChange={(event) => update("name", event.target.value)}
              placeholder="vd: Kế toán"
              value={draft.name}
            />
          </Field>

          <div className="col-span-full">
            <Field label="Mô tả">
              <TextArea
                maxLength={1000}
                onChange={(event) => update("description", event.target.value)}
                placeholder="Đơn vị phụ trách, mục đích tích hợp..."
                value={draft.description}
              />
            </Field>
          </div>

          {internal ? null : (
          <fieldset className="col-span-full grid gap-2">
            <legend className="mb-2 text-xs font-bold text-[#536171]">
              Loại phân hệ
              {!isEdit ? <span className="ml-1 text-[#c4422e]">*</span> : null}
            </legend>
            <div className="grid grid-cols-2 gap-2 max-sm:grid-cols-1">
              {APPLICATION_TYPE_OPTIONS.map((option) => {
                const checked = draft.type === option.value;
                return (
                  <label
                    className={`flex items-start gap-3 rounded-xl border px-3 py-2.5 transition-colors ${
                      checked ? "border-[#159734] bg-[#f4faf5]" : "border-[#dce5e1] bg-white"
                    } ${isEdit ? "cursor-not-allowed opacity-70" : "cursor-pointer hover:border-[#159734]"}`}
                    key={option.value}
                  >
                    <input
                      checked={checked}
                      className="mt-0.5 size-4 accent-[#159734]"
                      disabled={isEdit}
                      name="application-type"
                      onChange={() => update("type", option.value)}
                      type="radio"
                    />
                    <span className="grid gap-0.5">
                      <span className="text-sm font-bold text-[#172317]">{option.label}</span>
                      <span className="text-xs font-semibold text-[#697684]">{option.description}</span>
                    </span>
                  </label>
                );
              })}
            </div>
          </fieldset>
          )}

          {draft.type === "WEB" ? (
            <>
              <div className="col-span-full">
                <Field
                  hint="Mỗi dòng một địa chỉ. Bắt buộc https (http chỉ dùng cho localhost), không dùng ký tự *."
                  label="Redirect URI"
                  required
                >
                  <TextArea
                    onChange={(event) => update("redirectUris", event.target.value)}
                    placeholder={"https://ketoan.hvtra.vn/callback\nhttp://localhost:4200/callback"}
                    spellCheck={false}
                    value={draft.redirectUris}
                  />
                </Field>
              </div>
              <label
                className={`col-span-full flex items-start gap-3 rounded-xl border border-[#dce5e1] bg-white px-3 py-2.5 ${
                  isEdit ? "cursor-not-allowed opacity-70" : "cursor-pointer"
                }`}
              >
                <input
                  checked={draft.serviceAccount}
                  className="mt-0.5 size-4 accent-[#159734]"
                  disabled={isEdit}
                  onChange={(event) => update("serviceAccount", event.target.checked)}
                  type="checkbox"
                />
                <span className="grid gap-0.5">
                  <span className="text-sm font-bold text-[#172317]">Backend của phân hệ cũng tự gọi API HVTra</span>
                  <span className="text-xs font-semibold text-[#697684]">
                    Bật service account để cấp quyền gọi API (ví dụ đồng bộ đơn hàng). Không đổi được sau khi tạo.
                  </span>
                </span>
              </label>
            </>
          ) : null}

          {hasPortal ? (
            <PortalFields
              draft={draft}
              internal={internal}
              rolesEditable={rolesEditable}
              update={update}
            />
          ) : null}

          {error ? (
            <div
              className="col-span-full flex items-start gap-2 rounded-xl border border-[#f1c8c1] bg-[#fff5f3] px-4 py-3 text-sm font-bold text-[#a43a2a]"
              role="alert"
            >
              <AlertCircle className="mt-0.5 shrink-0" size={16} aria-hidden="true" />
              {error}
            </div>
          ) : null}
        </div>

        <DialogFooter>
          <Button disabled={submitting} onClick={onCancel}>
            Hủy
          </Button>
          <Button disabled={submitting} type="submit" variant="primary">
            {submitting ? <LoaderCircle className="animate-spin" size={16} aria-hidden="true" /> : null}
            {submitting ? "Đang lưu..." : isEdit ? "Lưu thay đổi" : "Đăng ký phân hệ"}
          </Button>
        </DialogFooter>
      </form>
    </DialogContent>
  );
}

/** Cách hiển thị trên màn chọn phân hệ: đường dẫn, icon, màu, thứ tự, vai trò được thấy. */
function PortalFields({
  draft,
  internal,
  rolesEditable,
  update,
}: {
  draft: ApplicationDraft;
  internal: boolean;
  rolesEditable: boolean;
  update: <K extends keyof ApplicationDraft>(key: K, value: ApplicationDraft[K]) => void;
}) {
  function toggleRole(role: string, checked: boolean) {
    update("roles", checked ? [...draft.roles, role] : draft.roles.filter((current) => current !== role));
  }

  return (
    <section className="col-span-full grid gap-4 rounded-xl border border-[#dce5e1] bg-[#fbfdfb] p-4">
      <div className="flex items-start gap-4">
        <div className="grid flex-1 gap-0.5">
          <h3 className="text-sm font-bold text-[#172317]">Màn chọn phân hệ</h3>
          <p className="text-xs font-semibold text-[#697684]">
            Sau khi đăng nhập, người dùng thấy phân hệ này nếu có một trong các vai trò được chọn. Quản trị hệ thống
            luôn thấy tất cả.
          </p>
        </div>
        <div className="grid w-28 shrink-0 justify-items-center gap-2 text-center" aria-label="Xem trước">
          <span className={`grid size-12 place-items-center rounded-2xl text-white ${applicationColorClass(draft.color)}`}>
            <ApplicationIcon name={draft.icon} size={22} />
          </span>
          <span className="line-clamp-2 text-[12px] font-medium text-[#172317]">{draft.name || "Tên phân hệ"}</span>
        </div>
      </div>

      <div className="grid grid-cols-[1fr_140px] gap-4 max-sm:grid-cols-1">
        <Field
          hint={
            internal
              ? "Đường dẫn trong HVTra, bắt đầu bằng /."
              : "https://... của phân hệ, hoặc đường dẫn trong HVTra bắt đầu bằng /. Để trống thì chưa hiện ra."
          }
          label="Đường dẫn mở phân hệ"
          required={internal}
        >
          <TextInput
            autoCapitalize="none"
            maxLength={2000}
            onChange={(event) => update("homeUrl", event.target.value)}
            placeholder={internal ? "/admin" : "https://ketoan.hvtra.vn"}
            spellCheck={false}
            value={draft.homeUrl}
          />
        </Field>
        <Field hint="Nhỏ đứng trước." label="Thứ tự">
          <TextInput
            inputMode="numeric"
            maxLength={4}
            onChange={(event) => update("displayOrder", event.target.value.replace(/\D/g, ""))}
            value={draft.displayOrder}
          />
        </Field>
      </div>

      <fieldset className="grid gap-2">
        <legend className="mb-2 text-xs font-bold text-[#536171]">Biểu tượng</legend>
        <div className="flex flex-wrap gap-1.5">
          {Object.entries(APPLICATION_ICONS).map(([key, { label }]) => (
            <button
              aria-label={label}
              aria-pressed={draft.icon === key}
              className={`grid size-9 place-items-center rounded-lg border transition-colors ${
                draft.icon === key
                  ? "border-[#159734] bg-[#eef7f0] text-[#159734]"
                  : "border-[#dce5e1] bg-white text-[#536171] hover:border-[#159734]"
              }`}
              key={key}
              onClick={() => update("icon", key)}
              title={label}
              type="button"
            >
              <ApplicationIcon name={key} size={17} />
            </button>
          ))}
        </div>
      </fieldset>

      <fieldset className="grid gap-2">
        <legend className="mb-2 text-xs font-bold text-[#536171]">Màu</legend>
        <div className="flex flex-wrap gap-2">
          {Object.entries(APPLICATION_COLORS).map(([key, { label, className }]) => (
            <button
              aria-label={label}
              aria-pressed={draft.color === key}
              className={`size-7 rounded-full ${className} ${
                draft.color === key ? "ring-2 ring-[#172317] ring-offset-2" : ""
              }`}
              key={key}
              onClick={() => update("color", key)}
              title={label}
              type="button"
            />
          ))}
        </div>
      </fieldset>

      <fieldset className="grid gap-2">
        <legend className="mb-2 text-xs font-bold text-[#536171]">Vai trò được vào</legend>
        {rolesEditable ? (
          <div className="grid grid-cols-2 gap-2 max-sm:grid-cols-1">
            {PORTAL_ROLE_OPTIONS.map((role) => (
              <label
                className="flex cursor-pointer items-center gap-2 rounded-lg border border-[#dce5e1] bg-white px-3 py-2 text-sm font-semibold text-[#172317]"
                key={role}
              >
                <input
                  checked={draft.roles.includes(role)}
                  className="size-4 accent-[#159734]"
                  onChange={(event) => toggleRole(role, event.target.checked)}
                  type="checkbox"
                />
                {ROLE_LABELS[role]}
              </label>
            ))}
          </div>
        ) : (
          <p className="text-xs font-semibold text-[#697684]">
            Chỉ tài khoản Quản trị hệ thống được vào phân hệ này.
          </p>
        )}
      </fieldset>

      <label
        className={`flex items-center gap-3 text-sm font-semibold text-[#172317] ${
          rolesEditable ? "cursor-pointer" : "cursor-not-allowed opacity-70"
        }`}
      >
        <input
          checked={draft.showInPortal}
          className="size-4 accent-[#159734]"
          disabled={!rolesEditable}
          onChange={(event) => update("showInPortal", event.target.checked)}
          type="checkbox"
        />
        Hiện trên màn chọn phân hệ
      </label>
    </section>
  );
}
