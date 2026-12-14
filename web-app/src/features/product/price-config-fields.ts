export const variantPriceFields = [
    { name: "productionCost", label: "Chi phí sản xuất (₫)", min: 0, step: 0.01 },
    { name: "profitPercent", label: "Lợi nhuận mong muốn (%)", min: -100, step: 0.000001 },
    { name: "sellingPrice", label: "Giá bán (₫)", min: 0, step: 0.01 }
] as const;

export const ingredientPriceFields = [
    { name: "purchasePrice", label: "Giá nhập / đơn vị (₫)", min: 0, step: 0.000001 },
    { name: "sellingPrice", label: "Giá bán / đơn vị (₫)", min: 0.01, step: 0.01 }
] as const;

