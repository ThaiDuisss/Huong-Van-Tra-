import { AlertCircle, KeyRound, LoaderCircle, Lock, LockOpen, Trash2 } from "lucide-react";
import { useState } from "react";

import { Button } from "@/components/ui/Button";
import { DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";

import { applicationApi, describeApplicationError } from "../services/application.api";
import type { ApplicationResponse, ApplicationSecretResponse } from "../types/application.types";

export type ApplicationAction = "toggle-status" | "rotate-secret" | "delete";

export type ApplicationActionResult =
  | { action: "toggle-status"; application: ApplicationResponse }
  | { action: "rotate-secret"; result: ApplicationSecretResponse }
  | { action: "delete"; application: ApplicationResponse };

function describe(action: ApplicationAction, application: ApplicationResponse) {
  const disabling = application.status === "ACTIVE";
  switch (action) {
    case "toggle-status":
      return {
        title: disabling ? "Tạm khóa phân hệ" : "Kích hoạt phân hệ",
        description: disabling
          ? "Phân hệ không xin được token mới. Token đã cấp vẫn dùng được tới khi hết hạn (vài phút)."
          : "Phân hệ xin lại token được với client secret hiện tại.",
        confirm: disabling ? "Tạm khóa" : "Kích hoạt",
        danger: disabling,
        icon: disabling ? Lock : LockOpen,
      };
    case "rotate-secret":
      return {
        title: "Cấp client secret mới",
        description:
          "Secret cũ hết hiệu lực ngay lập tức: phân hệ sẽ lỗi đăng nhập cho tới khi cập nhật secret mới.",
        confirm: "Cấp secret mới",
        danger: true,
        icon: KeyRound,
      };
    case "delete":
      return {
        title: "Xóa phân hệ",
        description:
          "Thông tin đăng nhập của phân hệ bị xóa vĩnh viễn và mã phân hệ không thể dùng lại. Không thể hoàn tác.",
        confirm: "Xóa phân hệ",
        danger: true,
        icon: Trash2,
      };
  }
}

/** Xác nhận các thao tác có ảnh hưởng tới phân hệ đang chạy: khóa/mở, đổi secret, xóa. */
export function ApplicationActionDialog({
  action,
  application,
  onCancel,
  onDone,
}: {
  action: ApplicationAction;
  application: ApplicationResponse;
  onCancel: () => void;
  onDone: (result: ApplicationActionResult) => void;
}) {
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState("");
  const view = describe(action, application);
  const Icon = view.icon;

  async function confirm() {
    setSubmitting(true);
    setError("");
    try {
      if (action === "toggle-status") {
        const updated = await applicationApi.changeStatus(application.id, application.status !== "ACTIVE");
        onDone({ action, application: updated });
      } else if (action === "rotate-secret") {
        onDone({ action, result: await applicationApi.rotateSecret(application.id) });
      } else {
        await applicationApi.remove(application.id);
        onDone({ action, application });
      }
    } catch (cause) {
      setError(describeApplicationError(cause));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <DialogContent className="w-[min(520px,calc(100vw-32px))]">
      <DialogHeader>
        <DialogTitle className="flex items-center gap-2">
          <Icon className={view.danger ? "text-[#c4422e]" : "text-[#159734]"} size={18} aria-hidden="true" />
          {view.title}
        </DialogTitle>
        <DialogDescription>{view.description}</DialogDescription>
      </DialogHeader>
      <div className="px-6 py-5 text-sm font-semibold text-[#425047]">
        <div className="rounded-xl border border-[#eef2f0] bg-[#f8faf9] p-4">
          Phân hệ <strong className="font-black text-[#172317]">{application.name}</strong> (
          <span className="font-mono">{application.code}</span>)
        </div>
        {error ? (
          <div
            className="mt-4 flex gap-2 rounded-xl border border-[#f1c8c1] bg-[#fff5f3] p-3 text-sm font-bold text-[#a43a2a]"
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
        <Button disabled={submitting} onClick={() => void confirm()} variant={view.danger ? "danger" : "primary"}>
          {submitting ? <LoaderCircle className="animate-spin" size={16} aria-hidden="true" /> : null}
          {submitting ? "Đang xử lý..." : view.confirm}
        </Button>
      </DialogFooter>
    </DialogContent>
  );
}
