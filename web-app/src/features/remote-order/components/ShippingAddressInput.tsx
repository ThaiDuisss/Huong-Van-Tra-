import { useEffect, useMemo, useState } from "react";

import { Field, TextInput } from "../../../components/ui/Field";
import { SearchableDropdown } from "../../manufacturing/components/shared/SearchableDropdown";
import { addressKitApi, type AdministrativeUnit, type ShippingAddressValue } from "../services/address-kit.api";

export interface ShippingAddressErrors {
    province?: string;
    ward?: string;
    detail?: string;
}

interface UnitsState {
    key: string;
    units: AdministrativeUnit[];
    error: string;
}

function toOptions(units: AdministrativeUnit[]) {
    return units.map((unit) => ({ id: unit.code, name: unit.name }));
}

/** Nhập địa chỉ giao hàng: chọn Tỉnh/Thành → Phường/Xã (danh mục AddressKit sau sáp nhập) + số nhà, đường. */
export function ShippingAddressInput({
    value,
    onChange,
    errors = {}
}: {
    value: ShippingAddressValue;
    onChange: (next: ShippingAddressValue) => void;
    errors?: ShippingAddressErrors;
}) {
    const [provinces, setProvinces] = useState<UnitsState>({ key: "", units: [], error: "" });
    const [provinceReload, setProvinceReload] = useState(0);
    const [communes, setCommunes] = useState<UnitsState>({ key: "", units: [], error: "" });
    const [communeReload, setCommuneReload] = useState(0);

    const provinceKey = String(provinceReload);
    const communeKey = `${value.provinceCode}#${communeReload}`;

    useEffect(() => {
        let cancelled = false;
        addressKitApi
            .provinces()
            .then((units) => {
                if (!cancelled) setProvinces({ key: provinceKey, units, error: "" });
            })
            .catch(() => {
                if (!cancelled) setProvinces({ key: provinceKey, units: [], error: "Không tải được danh sách tỉnh/thành." });
            });
        return () => {
            cancelled = true;
        };
    }, [provinceKey]);

    useEffect(() => {
        if (!value.provinceCode) return;
        let cancelled = false;
        addressKitApi
            .communes(value.provinceCode)
            .then((units) => {
                if (!cancelled) setCommunes({ key: communeKey, units, error: "" });
            })
            .catch(() => {
                if (!cancelled) setCommunes({ key: communeKey, units: [], error: "Không tải được danh sách phường/xã." });
            });
        return () => {
            cancelled = true;
        };
    }, [communeKey, value.provinceCode]);

    const provincesLoading = provinces.key !== provinceKey;
    const communesReady = Boolean(value.provinceCode) && communes.key === communeKey;
    const provinceOptions = useMemo(() => toOptions(provinces.units), [provinces.units]);
    const communeOptions = useMemo(() => (communesReady ? toOptions(communes.units) : []), [communes.units, communesReady]);
    const communeError = communesReady ? communes.error : "";

    function pickProvince(code: string) {
        if (code === value.provinceCode) return;
        const province = provinces.units.find((unit) => unit.code === code);
        onChange({
            ...value,
            provinceCode: province?.code ?? "",
            provinceName: province?.name ?? "",
            wardCode: "",
            wardName: ""
        });
    }

    function pickWard(code: string) {
        const ward = communes.units.find((unit) => unit.code === code);
        onChange({ ...value, wardCode: ward?.code ?? "", wardName: ward?.name ?? "" });
    }

    return (
        <div className="grid gap-3">
            <Field as="div" error={errors.province || provinces.error} label="Tỉnh/Thành phố" required>
                <SearchableDropdown
                    emptyText={provincesLoading ? "Đang tải..." : "Không tìm thấy tỉnh/thành"}
                    loading={provincesLoading}
                    onChange={pickProvince}
                    options={provinceOptions}
                    placeholder="Chọn tỉnh/thành phố"
                    selectedName={value.provinceName || undefined}
                    value={value.provinceCode}
                />
                {provinces.error ? (
                    <button
                        className="justify-self-start text-xs font-bold text-[#159734] hover:underline"
                        onClick={() => setProvinceReload((current) => current + 1)}
                        type="button"
                    >
                        Thử lại
                    </button>
                ) : null}
            </Field>
            <Field as="div" error={errors.ward || communeError} label="Phường/Xã" required>
                <SearchableDropdown
                    disabled={!value.provinceCode}
                    emptyText={value.provinceCode && !communesReady ? "Đang tải..." : "Không tìm thấy phường/xã"}
                    loading={Boolean(value.provinceCode) && !communesReady}
                    onChange={pickWard}
                    options={communeOptions}
                    placeholder={value.provinceCode ? "Chọn phường/xã" : "Chọn tỉnh/thành trước"}
                    selectedName={value.wardName || undefined}
                    value={value.wardCode}
                />
                {communeError ? (
                    <button
                        className="justify-self-start text-xs font-bold text-[#159734] hover:underline"
                        onClick={() => setCommuneReload((current) => current + 1)}
                        type="button"
                    >
                        Thử lại
                    </button>
                ) : null}
            </Field>
            <Field error={errors.detail} label="Số nhà, tên đường" required>
                <TextInput
                    invalid={Boolean(errors.detail)}
                    maxLength={300}
                    onChange={(event) => onChange({ ...value, detail: event.target.value })}
                    placeholder="VD: 12 Lê Lợi, tổ 3"
                    value={value.detail}
                />
            </Field>
        </div>
    );
}
