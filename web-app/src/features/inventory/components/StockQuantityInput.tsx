import { type ComponentProps, useLayoutEffect, useRef, useState } from "react";

import { TextInput } from "../../../components/ui/Field";
import { formatStockQuantity } from "../utils/inventory-format";

type StockQuantityInputProps = Omit<ComponentProps<typeof TextInput>, "type" | "value" | "onChange" | "ref"> & {
    value: string | number;
    onValueChange: (value: string) => void;
};

function groupQuantity(value: string) {
    const [whole, fraction] = value.split(".");
    const grouped = whole.replace(/\B(?=(\d{3})+(?!\d))/g, ".");
    return fraction === undefined ? grouped : `${grouped || "0"},${fraction}`;
}

export function StockQuantityInput({ value, onValueChange, min, max, step, ...props }: StockQuantityInputProps) {
    const input = useRef<HTMLInputElement>(null);
    const caret = useRef<number | null>(null);
    const [draft, setDraft] = useState<string | null>(null);
    const numeric = Number(value);
    const display = draft !== null && Number(draft) === numeric
        ? groupQuantity(draft)
        : value === "" || !Number.isFinite(numeric) ? String(value) : formatStockQuantity(numeric);

    useLayoutEffect(() => {
        const field = input.current;
        if (!field) return;
        if (caret.current !== null) {
            field.setSelectionRange(caret.current, caret.current);
            caret.current = null;
        }
        const increment = Number(step);
        const units = increment > 0 ? (numeric - Number(min ?? 0)) / increment : 0;
        const invalidStep = Math.abs(units - Math.round(units)) > 1e-7;
        const invalid = !Number.isFinite(numeric) || (min != null && numeric < Number(min)) || (max != null && numeric > Number(max)) || invalidStep;
        field.setCustomValidity(value !== "" && invalid ? "Số lượng không hợp lệ." : "");
    }, [value, min, max, step, numeric, draft]);

    return (
        <TextInput
            {...props}
            ref={input}
            type="text"
            inputMode={Number(step) === 1 ? "numeric" : "decimal"}
            value={display}
            onFocus={(event) => {
                setDraft(value === "" || !Number.isFinite(numeric) ? null : String(numeric));
                if (event.currentTarget.value.endsWith(",0")) event.currentTarget.select();
            }}
            onBlur={() => setDraft(null)}
            onPaste={(event) => {
                const text = event.clipboardData.getData("text").trim();
                if (text.length > 48 || !/^(?:\d+|\d{1,3}(?:\.\d{3})+)(?:,\d+)?$/.test(text)) event.preventDefault();
            }}
            onChange={(event) => {
                const field = event.currentTarget;
                const text = field.value.trim();
                const raw = text.replaceAll(".", "").replace(",", ".");
                if (raw.length > 32 || !/^\d*(?:\.\d*)?$/.test(raw) || !Number.isFinite(Number(raw))) return;
                const next = raw.startsWith(".") ? "0" + raw : raw;
                const formatted = groupQuantity(next);
                const position = field.selectionStart ?? text.length;
                const offset = text.slice(position).replaceAll(".", "").length;
                let index = formatted.length;
                for (let left = offset; left > 0 && index > 0; index--) {
                    if (formatted[index - 1] !== ".") left--;
                }
                if (formatted === display) {
                    field.setSelectionRange(position, position);
                    return;
                }
                caret.current = index;
                setDraft(next);
                onValueChange(next.endsWith(".") ? next.slice(0, -1) : next);
            }}
        />
    );
}
