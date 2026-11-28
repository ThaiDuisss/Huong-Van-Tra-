import { Check, Copy } from "lucide-react";
import { useEffect, useState } from "react";

import { IconButton } from "@/components/ui/Button";
import { StatusBadge } from "@/components/ui/StatusBadge";

import type { ApplicationStatus, ApplicationType } from "../types/application.types";
import { getApplicationTypeLabel } from "../utils/application.utils";

export function ApplicationStatusBadge({ status }: { status: ApplicationStatus }) {
  return (
    <StatusBadge dot tone={status === "ACTIVE" ? "success" : "danger"}>
      {status === "ACTIVE" ? "Đang hoạt động" : "Tạm khóa"}
    </StatusBadge>
  );
}

export function ApplicationTypeBadge({ type, serviceAccount }: { type: ApplicationType; serviceAccount: boolean }) {
  return (
    <span className="flex flex-wrap gap-1">
      <StatusBadge shape="tag" tone={type === "WEB" ? "sky" : type === "INTERNAL" ? "neutral" : "violet"}>
        {getApplicationTypeLabel(type)}
      </StatusBadge>
      {type === "WEB" && serviceAccount ? (
        <StatusBadge shape="tag" tone="neutral">
          + gọi API
        </StatusBadge>
      ) : null}
    </span>
  );
}

/** Sao chép một giá trị vào clipboard, hiện dấu tích ngắn sau khi chép. */
export function CopyValueButton({ label = "Sao chép", value }: { label?: string; value: string }) {
  const [copied, setCopied] = useState(false);

  useEffect(() => {
    if (!copied) return;
    const timer = window.setTimeout(() => setCopied(false), 1500);
    return () => window.clearTimeout(timer);
  }, [copied]);

  return (
    <IconButton
      aria-label={copied ? "Đã sao chép" : label}
      className="text-[#8793a1] hover:text-[#159734]"
      onClick={() => {
        void navigator.clipboard?.writeText(value).then(() => setCopied(true));
      }}
      size="xs"
      title={copied ? "Đã sao chép" : label}
    >
      {copied ? <Check size={14} aria-hidden="true" /> : <Copy size={14} aria-hidden="true" />}
    </IconButton>
  );
}
