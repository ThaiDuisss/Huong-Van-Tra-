import type {
  DeliveryAddressSnapshot,
  DeliveryCheckoutState,
  DeliveryOption,
  DeliveryPriority,
  DeliverySelectionSource,
  DeliveryTotals,
  DeliveryUrgency,
  ManualDeliveryAddress
} from "../types/delivery.types";
import type { SaleTotals } from "../types/sale.types";

function numberOrNull(value: string) {
  const numberValue = Number(value);

  return Number.isFinite(numberValue) ? numberValue : null;
}

export function manualAddressToSnapshot(
  address: ManualDeliveryAddress,
  deliveryNote = ""
): DeliveryAddressSnapshot {
  return {
    recipientName: address.recipientName.trim(),
    recipientPhone: address.recipientPhone.trim(),
    deliveryAddress:
      address.fullAddress.trim() ||
      [
        address.addressLine,
        address.wardName,
        address.districtName,
        address.provinceName
      ]
        .filter(Boolean)
        .join(", "),
    deliveryProvinceCode: address.provinceCode.trim(),
    deliveryDistrictCode: address.districtCode.trim(),
    deliveryWardCode: address.wardCode.trim(),
    deliveryLatitude: numberOrNull(address.latitude),
    deliveryLongitude: numberOrNull(address.longitude),
    deliveryNote: deliveryNote || address.deliveryNote.trim()
  };
}

export function getSelectedDeliveryOption(
  options: DeliveryOption[],
  optionId: string | null
) {
  return options.find((option) => option.optionId === optionId) ?? null;
}

export function isDeliveryOptionSelectable(
  option: DeliveryOption,
  urgency: DeliveryUrgency,
  customerAcceptedWait = false
) {
  if (option.availableNow) {
    return true;
  }

  if (!option.availableLater) {
    return false;
  }

  return urgency !== "ASAP" || customerAcceptedWait;
}

export function selectPreferredDeliveryOption({
  options,
  recommendedOptionId,
  urgency,
  currentOptionId,
  currentSelectionSource,
  customerAcceptedWait = false
}: {
  options: DeliveryOption[];
  recommendedOptionId?: string | null;
  urgency: DeliveryUrgency;
  currentOptionId?: string | null;
  currentSelectionSource?: DeliverySelectionSource;
  customerAcceptedWait?: boolean;
}) {
  const selectableOptions = options.filter((option) =>
    isDeliveryOptionSelectable(option, urgency, customerAcceptedWait)
  );
  const currentOption = selectableOptions.find(
    (option) => option.optionId === currentOptionId && !isQuoteExpired(option)
  );

  if (currentOption && currentSelectionSource === "MANUAL") {
    return {
      option: currentOption,
      source: "MANUAL" as const
    };
  }

  if (currentOption && currentSelectionSource === "MANAGER_OVERRIDE") {
    return {
      option: currentOption,
      source: "MANAGER_OVERRIDE" as const
    };
  }

  const recommendedOption =
    selectableOptions.find((option) => option.optionId === recommendedOptionId) ??
    selectableOptions.find((option) => option.recommended);

  if (recommendedOption) {
    return {
      option: recommendedOption,
      source:
        currentOptionId && currentOptionId !== recommendedOption.optionId
          ? ("AUTO_FALLBACK" as const)
          : ("RECOMMENDED" as const)
    };
  }

  return (
    selectableOptions[0]
      ? {
          option: selectableOptions[0],
          source: currentOptionId || recommendedOptionId
            ? ("AUTO_FALLBACK" as const)
            : ("RECOMMENDED" as const)
        }
      : {
          option: null,
          source: "RECOMMENDED" as const
        }
  );
}

export function isQuoteExpired(option: DeliveryOption | null, now = Date.now()) {
  const expiresAt = option?.quoteExpiresAt ?? option?.expiresAt;

  if (!expiresAt) {
    return false;
  }

  return Date.parse(expiresAt) <= now;
}

export function getDefaultDeliveryPriority(urgency: DeliveryUrgency) {
  return urgency === "ASAP"
    ? ("FASTEST" satisfies DeliveryPriority)
    : ("BALANCED" satisfies DeliveryPriority);
}

export function calculateDeliveryTotals(
  totals: SaleTotals,
  shippingFee: number,
  depositPaidAmount: number,
  paidAmount = 0
): DeliveryTotals {
  const grandTotal = Math.max(0, totals.total + shippingFee);
  const codAmount = Math.max(0, grandTotal - depositPaidAmount - paidAmount);

  return {
    itemTotal: totals.subtotal,
    discountAmount: totals.discountAmount,
    shippingFee,
    grandTotal,
    paidAmount,
    depositPaidAmount,
    codAmount
  };
}

export function isPhoneValid(value: string) {
  return /^(0|\+84)\d{8,10}$/.test(value.replace(/\s/g, ""));
}

export function getDeliverySnapshotFromState(state: DeliveryCheckoutState) {
  return manualAddressToSnapshot(state.manualAddress, state.deliveryNote);
}
