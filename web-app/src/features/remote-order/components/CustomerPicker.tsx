import { UserPlus, X } from "lucide-react";
import { useEffect, useState } from "react";

import { Button } from "../../../components/ui/Button";
import { Field, TextInput } from "../../../components/ui/Field";
import { SearchInput } from "../../../components/ui/SearchInput";
import { customerApi } from "../../customer/services/customer.api";
import { posCustomerApi } from "../../sales/services/posCustomer.api";
import { getErrorMessage } from "../services/quotation.format";

export interface PickedCustomer {
    id: string;
    name: string;
    phone: string;
}

interface CustomerPickerProps {
    value: PickedCustomer | null;
    onChange: (customer: PickedCustomer | null) => void;
    error?: string;
    disabled?: boolean;
}

/** Chọn khách theo tên / SĐT (không hiện mã kỹ thuật), hoặc tạo nhanh khách mới. */
export function CustomerPicker({ value, onChange, error, disabled = false }: CustomerPickerProps) {
    const [keyword, setKeyword] = useState("");
    const [results, setResults] = useState<PickedCustomer[]>([]);
    const [searching, setSearching] = useState(false);
    const [creating, setCreating] = useState(false);
    const [newName, setNewName] = useState("");
    const [newPhone, setNewPhone] = useState("");
    const [createError, setCreateError] = useState("");
    const [saving, setSaving] = useState(false);

    useEffect(() => {
        const query = keyword.trim();
        if (!query) return;
        const controller = new AbortController();
        const timer = window.setTimeout(() => {
            setSearching(true);
            posCustomerApi
                .searchCustomerInfo(query, 0, controller.signal)
                .then((page) => {
                    setResults(page.content.map((customer) => ({
                        id: customer.id,
                        name: customer.name,
                        phone: customer.phone
                    })));
                })
                .catch(() => {
                    if (!controller.signal.aborted) setResults([]);
                })
                .finally(() => {
                    if (!controller.signal.aborted) setSearching(false);
                });
        }, 300);
        return () => {
            window.clearTimeout(timer);
            controller.abort();
        };
    }, [keyword]);

    function changeKeyword(next: string) {
        setKeyword(next);
        if (!next.trim()) setResults([]);
    }

    function pick(customer: PickedCustomer) {
        onChange(customer);
        setKeyword("");
        setResults([]);
    }

    async function createCustomer() {
        if (!newName.trim() || !newPhone.trim()) {
            setCreateError("Vui lòng nhập tên và số điện thoại.");
            return;
        }
        setSaving(true);
        setCreateError("");
        try {
            const created = await customerApi.create({ fullName: newName.trim(), phone: newPhone.trim() });
            pick({ id: created.id, name: created.fullName, phone: created.phone ?? newPhone.trim() });
            setCreating(false);
            setNewName("");
            setNewPhone("");
        } catch (saveError) {
            setCreateError(getErrorMessage(saveError, "Không tạo được khách hàng."));
        } finally {
            setSaving(false);
        }
    }

    if (value) {
        return (
            <Field as="div" error={error} label="Khách hàng" required>
                <div className="flex items-center justify-between gap-3 rounded-lg border border-[#dfe6ee] bg-[#f7faf8] px-3 py-2">
                    <div className="min-w-0">
                        <p className="truncate font-black text-[#172317]">{value.name}</p>
                        <p className="text-xs font-semibold text-[#697684]">{value.phone || "Chưa có SĐT"}</p>
                    </div>
                    {!disabled ? (
                        <Button onClick={() => onChange(null)} size="sm" variant="ghost">
                            <X aria-hidden="true" size={14} />
                            Đổi khách
                        </Button>
                    ) : null}
                </div>
            </Field>
        );
    }

    return (
        <Field as="div" error={error} label="Khách hàng" required>
            <div className="relative grid gap-2">
                <div className="flex gap-2">
                    <SearchInput
                        aria-label="Tìm khách hàng"
                        className="flex-1"
                        controlSize="md"
                        onChange={changeKeyword}
                        placeholder="Tên hoặc số điện thoại khách"
                        value={keyword}
                    />
                    <Button onClick={() => setCreating((current) => !current)}>
                        <UserPlus aria-hidden="true" size={16} />
                        Khách mới
                    </Button>
                </div>

                {keyword.trim() ? (
                    <ul className="absolute left-0 right-0 top-11 z-20 max-h-64 overflow-y-auto rounded-lg border border-[#dfe6ee] bg-white shadow-lg">
                        {searching ? (
                            <li className="px-3 py-2 text-sm font-semibold text-[#697684]">Đang tìm...</li>
                        ) : results.length === 0 ? (
                            <li className="px-3 py-2 text-sm font-semibold text-[#697684]">
                                Không tìm thấy khách. Bấm "Khách mới" để tạo.
                            </li>
                        ) : (
                            results.map((customer) => (
                                <li key={customer.id}>
                                    <button
                                        className="flex w-full justify-between gap-3 px-3 py-2 text-left text-sm hover:bg-[#f2f7f4]"
                                        onClick={() => pick(customer)}
                                        type="button"
                                    >
                                        <span className="font-bold text-[#172317]">{customer.name}</span>
                                        <span className="font-semibold text-[#697684]">{customer.phone}</span>
                                    </button>
                                </li>
                            ))
                        )}
                    </ul>
                ) : null}

                {creating ? (
                    <div className="grid gap-2 rounded-lg border border-[#dfe6ee] p-3 sm:grid-cols-[1fr_1fr_auto] sm:items-end">
                        <Field label="Tên khách" required>
                            <TextInput onChange={(event) => setNewName(event.target.value)} value={newName} />
                        </Field>
                        <Field label="Số điện thoại" required>
                            <TextInput
                                inputMode="tel"
                                onChange={(event) => setNewPhone(event.target.value)}
                                value={newPhone}
                            />
                        </Field>
                        <Button disabled={saving} onClick={() => void createCustomer()} variant="primary">
                            {saving ? "Đang lưu..." : "Tạo khách"}
                        </Button>
                        {createError ? (
                            <p className="text-xs font-semibold text-red-600 sm:col-span-3" role="alert">{createError}</p>
                        ) : null}
                    </div>
                ) : null}
            </div>
        </Field>
    );
}
