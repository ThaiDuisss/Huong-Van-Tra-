import { useState } from "react";

import { Button } from "../../../components/ui/Button";
import { Field, TextArea } from "../../../components/ui/Field";
import { ModalShell } from "../../../components/ui/Overlay";
import { getErrorMessage } from "../services/quotation.format";

interface ReasonDialogProps {
    title: string;
    description: string;
    confirmLabel: string;
    danger?: boolean;
    onConfirm: (reason: string) => Promise<void>;
    onClose: () => void;
}

/** Hộp thoại bắt buộc nhập lý do: mở lại, khách từ chối, huỷ báo giá. */
export function ReasonDialog({ title, description, confirmLabel, danger = false, onConfirm, onClose }: ReasonDialogProps) {
    const [reason, setReason] = useState("");
    const [submitting, setSubmitting] = useState(false);
    const [error, setError] = useState("");

    async function submit() {
        if (!reason.trim()) {
            setError("Vui lòng nhập lý do.");
            return;
        }
        setSubmitting(true);
        setError("");
        try {
            await onConfirm(reason.trim());
        } catch (submitError) {
            setError(getErrorMessage(submitError, "Không thực hiện được. Vui lòng thử lại."));
            setSubmitting(false);
        }
    }

    return (
        <ModalShell
            className="grid w-full max-w-[480px]"
            closeOnBackdrop={false}
            closeOnEscape={!submitting}
            labelledBy="quotation-reason-title"
            onClose={onClose}
        >
            <header className="border-b border-[#e8eef0] px-5 py-4">
                <h2 className="text-xl font-black text-[#172317]" id="quotation-reason-title">{title}</h2>
                <p className="text-sm font-semibold text-[#697684]">{description}</p>
            </header>
            <div className="grid gap-3 px-5 py-4">
                <Field error={error} label="Lý do" required>
                    <TextArea
                        autoFocus
                        maxLength={500}
                        onChange={(event) => setReason(event.target.value)}
                        value={reason}
                    />
                </Field>
            </div>
            <footer className="flex justify-end gap-3 border-t border-[#e8eef0] px-5 py-4">
                <Button disabled={submitting} onClick={onClose}>Đóng</Button>
                <Button
                    disabled={submitting}
                    onClick={() => void submit()}
                    variant={danger ? "danger" : "primary"}
                >
                    {submitting ? "Đang xử lý..." : confirmLabel}
                </Button>
            </footer>
        </ModalShell>
    );
}
