import { AlertCircle, LoaderCircle } from "lucide-react";
import { type FormEvent, useState } from "react";

import { Button } from "@/components/ui/Button";
import { DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Field, TextArea, TextInput } from "@/components/ui/Field";

import { applicationApi, describeApplicationError } from "../services/application.api";
import type { ApplicationResponse, ApplicationSecretResponse, ApplicationType } from "../types/application.types";
import {
  APPLICATION_TYPE_OPTIONS,
  normalizeApplicationCode,
  parseRedirectUris,
  validateApplicationForm,
} from "../utils/application.utils";

interface ApplicationDraft {
  code: string;
  name: string;
  description: string;
  type: ApplicationType;
  serviceAccount: boolean;
  redirectUris: string;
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
  }));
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
    if (validationError) {
      setError(validationError);
      return;
    }

    setSubmitting(true);
    setError("");
    const description = draft.description.trim() || null;
    try {
      if (application) {
        onUpdated?.(
          await applicationApi.update(application.id, { name: draft.name.trim(), description, redirectUris }),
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
            ? `Cập nhật thông tin của phân hệ ${application.code}. Mã và loại phân hệ không thể thay đổi.`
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
