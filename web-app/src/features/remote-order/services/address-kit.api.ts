/**
 * Danh mục hành chính 2 cấp (tỉnh/thành → phường/xã) từ AddressKit (https://addresskit.cas.so).
 *
 * API bên ngoài không trả header CORS nên gọi qua đường dẫn cùng origin `/address-kit`
 * (Vite dev proxy và nginx chuyển tiếp tới https://production.cas.so/address-kit).
 * Không đi qua `apiClient` vì đây không phải API của hệ thống và không được gửi kèm token.
 * Chỉ dùng ở frontend: địa chỉ được ghép thành chuỗi trước khi gửi backend.
 */

const BASE_URL = "/address-kit/latest";

export interface AdministrativeUnit {
    code: string;
    name: string;
}

interface ProvincesResponse {
    provinces: AdministrativeUnit[];
}

interface CommunesResponse {
    communes: AdministrativeUnit[];
}

let provincesPromise: Promise<AdministrativeUnit[]> | null = null;
const communesPromises = new Map<string, Promise<AdministrativeUnit[]>>();

async function getJson<T>(path: string): Promise<T> {
    const response = await fetch(`${BASE_URL}${path}`, { headers: { Accept: "application/json" } });
    if (!response.ok) throw new Error(`AddressKit trả lỗi ${response.status}`);
    return (await response.json()) as T;
}

function toUnits(units: AdministrativeUnit[]): AdministrativeUnit[] {
    return units.map(({ code, name }) => ({ code, name }));
}

/** Kết quả được nhớ trong phiên; lỗi thì bỏ nhớ để lần sau gọi lại. */
function remember<T>(load: () => Promise<T>, forget: () => void): Promise<T> {
    return load().catch((error: unknown) => {
        forget();
        throw error;
    });
}

export const addressKitApi = {
    provinces(): Promise<AdministrativeUnit[]> {
        provincesPromise ??= remember(
            () => getJson<ProvincesResponse>("/provinces").then((data) => toUnits(data.provinces ?? [])),
            () => {
                provincesPromise = null;
            }
        );
        return provincesPromise;
    },

    communes(provinceCode: string): Promise<AdministrativeUnit[]> {
        let promise = communesPromises.get(provinceCode);
        if (!promise) {
            promise = remember(
                () =>
                    getJson<CommunesResponse>(`/provinces/${encodeURIComponent(provinceCode)}/communes`)
                        .then((data) => toUnits(data.communes ?? []))
                        .then((units) => units.sort((a, b) => a.name.localeCompare(b.name, "vi-VN"))),
                () => communesPromises.delete(provinceCode)
            );
            communesPromises.set(provinceCode, promise);
        }
        return promise;
    }
};

export interface ShippingAddressValue {
    provinceCode: string;
    provinceName: string;
    wardCode: string;
    wardName: string;
    /** Số nhà, tên đường, thôn/ấp... */
    detail: string;
}

export const EMPTY_SHIPPING_ADDRESS: ShippingAddressValue = {
    provinceCode: "",
    provinceName: "",
    wardCode: "",
    wardName: "",
    detail: ""
};

const SEPARATOR = ", ";

/** Chuỗi gửi backend: "Số nhà đường, Phường/Xã, Tỉnh/Thành phố". */
export function formatShippingAddress(value: ShippingAddressValue): string {
    return [value.detail.trim(), value.wardName, value.provinceName].filter(Boolean).join(SEPARATOR);
}

function sameName(a: string, b: string) {
    return a.trim().toLocaleLowerCase("vi-VN") === b.trim().toLocaleLowerCase("vi-VN");
}

/**
 * Tách lại chuỗi đã lưu (định dạng của `formatShippingAddress`) khi sửa báo giá.
 * Không khớp danh mục (địa chỉ nhập tay trước đây, đơn vị đã sáp nhập...) thì đưa cả chuỗi vào `detail`.
 */
export async function parseShippingAddress(text: string): Promise<ShippingAddressValue> {
    const fallback = { ...EMPTY_SHIPPING_ADDRESS, detail: text };
    const parts = text.split(",").map((part) => part.trim());
    if (parts.length < 3) return fallback;

    try {
        const province = (await addressKitApi.provinces()).find((unit) => sameName(unit.name, parts[parts.length - 1]));
        if (!province) return fallback;
        const ward = (await addressKitApi.communes(province.code)).find((unit) => sameName(unit.name, parts[parts.length - 2]));
        if (!ward) return fallback;
        return {
            provinceCode: province.code,
            provinceName: province.name,
            wardCode: ward.code,
            wardName: ward.name,
            detail: parts.slice(0, -2).join(SEPARATOR)
        };
    } catch {
        return fallback;
    }
}
