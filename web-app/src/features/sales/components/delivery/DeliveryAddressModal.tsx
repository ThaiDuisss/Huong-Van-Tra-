import { Save } from "lucide-react";

import { Button } from "../../../../components/ui/Button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle
} from "../../../../components/ui/dialog";
import { TextInput } from "../../../../components/ui/Field";
import type {
  DeliveryAddressType,
  ManualDeliveryAddress
} from "../../types/delivery.types";

interface DeliveryAddressModalProps {
  manualAddress: ManualDeliveryAddress;
  open: boolean;
  onManualAddressChange(address: ManualDeliveryAddress): void;
  onOpenChange(open: boolean): void;
  onConfirm(): void;
}

const addressTypeOptions: Array<{ value: DeliveryAddressType; label: string }> = [
  { value: "HOME", label: "Nhà riêng" },
  { value: "OFFICE", label: "Công ty" },
  { value: "OTHER", label: "Khác" }
];

function updateManualAddress(
  address: ManualDeliveryAddress,
  key: keyof ManualDeliveryAddress,
  value: string
) {
  return {
    ...address,
    [key]: value
  };
}

export function DeliveryAddressModal({
  manualAddress,
  open,
  onManualAddressChange,
  onOpenChange,
  onConfirm
}: DeliveryAddressModalProps) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="w-[min(760px,calc(100vw-32px))]">
        <DialogHeader>
          <DialogTitle>Địa chỉ giao hàng</DialogTitle>
          <DialogDescription>
            Nhập địa chỉ người nhận cho đơn giao hàng.
          </DialogDescription>
        </DialogHeader>

        <div className="grid gap-4 px-6 py-5">
          <div className="grid max-h-[430px] gap-3 overflow-auto pr-1">
            <div className="grid grid-cols-2 gap-3">
              <Field
                label="Tên người nhận"
                value={manualAddress.recipientName}
                onChange={(value) =>
                  onManualAddressChange(updateManualAddress(manualAddress, "recipientName", value))
                }
              />
              <Field
                label="Số điện thoại"
                value={manualAddress.recipientPhone}
                onChange={(value) =>
                  onManualAddressChange(updateManualAddress(manualAddress, "recipientPhone", value))
                }
              />
            </div>
            <div className="grid grid-cols-3 gap-3">
              <Field label="Tỉnh/thành phố" value={manualAddress.provinceName} onChange={(value) => onManualAddressChange(updateManualAddress(manualAddress, "provinceName", value))} />
              <Field label="Quận/huyện" value={manualAddress.districtName} onChange={(value) => onManualAddressChange(updateManualAddress(manualAddress, "districtName", value))} />
              <Field label="Phường/xã" value={manualAddress.wardName} onChange={(value) => onManualAddressChange(updateManualAddress(manualAddress, "wardName", value))} />
            </div>
            <div className="grid grid-cols-3 gap-3">
              <Field label="Mã tỉnh" value={manualAddress.provinceCode} onChange={(value) => onManualAddressChange(updateManualAddress(manualAddress, "provinceCode", value))} />
              <Field label="Mã huyện" value={manualAddress.districtCode} onChange={(value) => onManualAddressChange(updateManualAddress(manualAddress, "districtCode", value))} />
              <Field label="Mã xã" value={manualAddress.wardCode} onChange={(value) => onManualAddressChange(updateManualAddress(manualAddress, "wardCode", value))} />
            </div>
            <Field label="Địa chỉ chi tiết" value={manualAddress.addressLine} onChange={(value) => onManualAddressChange(updateManualAddress(manualAddress, "addressLine", value))} />
            <Field label="Địa chỉ đầy đủ" value={manualAddress.fullAddress} onChange={(value) => onManualAddressChange(updateManualAddress(manualAddress, "fullAddress", value))} />
            <Field label="Ghi chú giao hàng" value={manualAddress.deliveryNote} onChange={(value) => onManualAddressChange(updateManualAddress(manualAddress, "deliveryNote", value))} />
            <div className="grid grid-cols-3 gap-3">
              <Field label="Latitude" value={manualAddress.latitude} onChange={(value) => onManualAddressChange(updateManualAddress(manualAddress, "latitude", value))} />
              <Field label="Longitude" value={manualAddress.longitude} onChange={(value) => onManualAddressChange(updateManualAddress(manualAddress, "longitude", value))} />
              <label className="grid gap-1 text-xs font-bold text-[#53678f]">
                Loại địa chỉ
                <select
                  value={manualAddress.addressType}
                  onChange={(event) =>
                    onManualAddressChange({
                      ...manualAddress,
                      addressType: event.currentTarget.value as DeliveryAddressType
                    })
                  }
                  className="h-10 rounded-lg border border-[#d8eadc] bg-white px-3 text-sm font-semibold text-[#172317]"
                >
                  {addressTypeOptions.map((option) => (
                    <option key={option.value} value={option.value}>
                      {option.label}
                    </option>
                  ))}
                </select>
              </label>
            </div>
          </div>
        </div>

        <DialogFooter>
          <Button onClick={() => onOpenChange(false)}>Đóng</Button>
          <Button
            onClick={() => {
              onConfirm();
              onOpenChange(false);
            }}
            variant="primary"
          >
            <Save size={16} aria-hidden="true" />
            Sử dụng địa chỉ này
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function Field({
  label,
  value,
  onChange
}: {
  label: string;
  value: string;
  onChange(value: string): void;
}) {
  return (
    <label className="grid gap-1 text-xs font-bold text-[#53678f]">
      {label}
      <TextInput value={value} onChange={(event) => onChange(event.currentTarget.value)} />
    </label>
  );
}
