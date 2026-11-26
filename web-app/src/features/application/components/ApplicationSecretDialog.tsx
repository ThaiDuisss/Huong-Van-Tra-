import { Eye, EyeOff, KeyRound, ShieldAlert } from "lucide-react";
import { useState } from "react";

import { Button, IconButton } from "@/components/ui/Button";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";

import type { ApplicationSecretResponse } from "../types/application.types";
import { buildConnectionText } from "../utils/application.utils";
import { CopyValueButton } from "./ApplicationBadges";

/**
 * Hiện client secret đúng một lần (sau khi tạo hoặc đổi secret). Secret chỉ nằm trong state của dialog này,
 * không lưu vào storage; chỉ đóng được sau khi xác nhận đã lưu.
 */
export function ApplicationSecretDialog({
  onClose,
  result,
  rotated = false,
}: {
  onClose: () => void;
  result: ApplicationSecretResponse;
  rotated?: boolean;
}) {
  const [acknowledged, setAcknowledged] = useState(false);
  const [visible, setVisible] = useState(false);
  const { application, clientSecret } = result;

  return (
    <Dialog
      onOpenChange={(open) => {
        if (!open && acknowledged) onClose();
      }}
      open
    >
      <DialogContent className="w-[min(680px,calc(100vw-32px))]">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2">
            <KeyRound className="text-[#159734]" size={18} aria-hidden="true" />
            {rotated ? "Secret mới của phân hệ" : "Đã đăng ký phân hệ"} {application.name}
          </DialogTitle>
          <DialogDescription>
            Gửi client_id và secret cho đội phát triển phân hệ qua kênh an toàn. Secret sẽ không hiển thị lại.
          </DialogDescription>
        </DialogHeader>

        <div className="grid max-h-[64vh] gap-4 overflow-y-auto px-6 py-5">
          <div className="flex items-start gap-2 rounded-xl border border-amber-100 bg-amber-50 px-4 py-3 text-xs font-bold text-amber-800">
            <ShieldAlert className="mt-0.5 shrink-0" size={16} aria-hidden="true" />
            <span>
              {rotated ? "Secret cũ đã hết hiệu lực ngay lập tức. " : ""}
              Đóng hộp thoại này là mất secret; nếu quên, chỉ có thể cấp secret mới.
            </span>
          </div>

          <dl className="grid gap-3 rounded-xl border border-[#e8eef0] bg-white p-4 text-sm">
            <div className="grid gap-1">
              <dt className="text-xs font-[900] text-[#697684]">client_id</dt>
              <dd className="flex items-center gap-1 font-mono text-[13px] font-semibold text-[#172317]">
                <span className="break-all">{application.connection.clientId}</span>
                <CopyValueButton label="Sao chép client_id" value={application.connection.clientId} />
              </dd>
            </div>
            <div className="grid gap-1">
              <dt className="text-xs font-[900] text-[#697684]">client_secret</dt>
              <dd className="flex items-center gap-1 font-mono text-[13px] font-semibold text-[#172317]">
                <span className="min-w-0 break-all">{visible ? clientSecret : "•".repeat(32)}</span>
                <IconButton
                  aria-label={visible ? "Ẩn secret" : "Hiện secret"}
                  onClick={() => setVisible((value) => !value)}
                  size="xs"
                >
                  {visible ? <EyeOff size={14} aria-hidden="true" /> : <Eye size={14} aria-hidden="true" />}
                </IconButton>
                <CopyValueButton label="Sao chép secret" value={clientSecret} />
              </dd>
            </div>
          </dl>

          <div className="grid gap-1.5">
            <div className="flex items-center justify-between">
              <span className="text-xs font-[900] text-[#697684]">Thông tin kết nối (không chứa secret)</span>
              <CopyValueButton label="Sao chép thông tin kết nối" value={buildConnectionText(application)} />
            </div>
            <pre className="overflow-x-auto whitespace-pre-wrap break-all rounded-xl border border-[#e8eef0] bg-[#f8faf9] p-3 font-mono text-[12px] text-[#425047]">
              {buildConnectionText(application)}
            </pre>
          </div>

          <label className="flex cursor-pointer items-start gap-3 rounded-xl border border-[#dce5e1] bg-white px-3 py-2.5">
            <input
              checked={acknowledged}
              className="mt-0.5 size-4 accent-[#159734]"
              onChange={(event) => setAcknowledged(event.target.checked)}
              type="checkbox"
            />
            <span className="text-sm font-bold text-[#172317]">Tôi đã lưu client secret ở nơi an toàn</span>
          </label>
        </div>

        <DialogFooter>
          <Button disabled={!acknowledged} onClick={onClose} variant="primary">
            Đóng
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
