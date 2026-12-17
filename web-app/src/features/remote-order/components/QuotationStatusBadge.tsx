import { StatusBadge } from "../../../components/ui/StatusBadge";
import { QUOTATION_STATUS_LABEL, QUOTATION_STATUS_TONE } from "../services/quotation.format";
import type { QuotationStatus } from "../types/quotation.types";

export function QuotationStatusBadge({ status }: { status: QuotationStatus }) {
    return (
        <StatusBadge shape="tag" tone={QUOTATION_STATUS_TONE[status]}>
            {QUOTATION_STATUS_LABEL[status]}
        </StatusBadge>
    );
}
