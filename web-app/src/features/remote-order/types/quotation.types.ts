export type QuotationStatus =
    | "DRAFT"
    | "PRICED"
    | "SENT"
    | "CONVERTED"
    | "REJECTED"
    | "EXPIRED"
    | "CANCELLED";

export interface QuotationItem {
    id: string;
    lineNo: number;
    productVariantId: string;
    sku?: string | null;
    productName?: string | null;
    variantName?: string | null;
    quantity: number;
    /** Giá sản phẩm lúc thêm vào báo giá (giá bán trong Catalog). */
    productPrice: number;
    /** Giá chốt chào khách, mặc định bằng giá sản phẩm, chỉ Manager sửa. */
    finalUnitPrice: number;
    lineAmount: number;
    /** Số lượng còn thiếu so với tồn khả dụng lúc lập báo giá, 0 = đủ hàng. */
    shortQuantity: number;
    priceChanged: boolean;
}

export interface QuotationHistory {
    fromStatus?: QuotationStatus | null;
    toStatus: QuotationStatus;
    reason?: string | null;
    changedByName?: string | null;
    changedAt: string;
}

export interface Quotation {
    id: string;
    quotationCode: string;
    status: QuotationStatus;
    branchId?: string | null;
    customerId: string;
    customerName: string;
    customerPhone?: string | null;
    recipientName: string;
    recipientPhone: string;
    shippingAddress: string;
    urgent: boolean;
    note?: string | null;
    totalAmount: number;
    expectedDeliveryDate?: string | null;
    validUntil?: string | null;
    pricedAt?: string | null;
    sentAt?: string | null;
    orderId?: string | null;
    orderCode?: string | null;
    rejectReason?: string | null;
    cancelReason?: string | null;
    createdAt?: string | null;
    items: QuotationItem[];
    histories: QuotationHistory[];
}

export interface QuotationSummary {
    id: string;
    quotationCode: string;
    status: QuotationStatus;
    customerName: string;
    customerPhone?: string | null;
    urgent: boolean;
    totalAmount: number;
    expectedDeliveryDate?: string | null;
    validUntil?: string | null;
    orderId?: string | null;
    createdAt?: string | null;
}

export interface QuotationPage {
    content: QuotationSummary[];
    totalElements: number;
    totalPages: number;
    number?: number;
    size?: number;
}

export interface QuotationItemInput {
    productVariantId: string;
    quantity: number;
}

export interface QuotationUpsertInput {
    branchId?: string | null;
    customerId: string;
    recipientName?: string;
    recipientPhone?: string;
    shippingAddress: string;
    urgent: boolean;
    note?: string;
    items: QuotationItemInput[];
}

export interface QuotationPriceLineInput {
    itemId: string;
    finalUnitPrice: number;
}

export interface QuotationFinalizeInput {
    items: QuotationPriceLineInput[];
    expectedDeliveryDate?: string;
    validUntil?: string;
}

export interface QuotationPricingPreview {
    totalAmount: number;
    changedLines: { productName: string; productPrice: number; finalUnitPrice: number }[];
    /** Chỉ tên sản phẩm có giá chốt dưới giá vốn, không có số giá vốn. */
    belowCostProducts: string[];
    expectedDeliveryDate: string;
    validUntil: string;
}

export type QuotationPaymentMethod = "CASH" | "BANK_TRANSFER";

export interface QuotationConvertInput {
    paymentMethod?: QuotationPaymentMethod;
    depositAmount?: number;
    paidAmount?: number;
}

export interface QuotationConvertResult {
    quotation: Quotation;
    order: { id: string; orderCode: string; paymentStatus?: string | null; status?: string | null };
}
