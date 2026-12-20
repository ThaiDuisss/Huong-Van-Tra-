import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";

import { TasteSurveyHistoryEntry } from "./TasteSurveyHistoryEntry";
import type { TasteSurvey, TasteTaxonomy } from "../services/tasteSurvey.api";

const v4Taxonomy: TasteTaxonomy = {
    versionCode: "hvtra-tea-v4",
    manifestSha256: "4".repeat(64),
    state: "PUBLISHED",
    current: true,
    manifest: {
        schemaVersion: 2,
        versionCode: "hvtra-tea-v4",
        attributes: [
            {
                attributeCode: "TEA_TYPE",
                label: "Nhóm trà",
                displayOrder: 1,
                selectionKind: "ENUM_SINGLE",
                maxSelections: 1,
                values: [
                    { valueCode: "HERBAL", label: "Trà thảo mộc", displayOrder: 1 },
                    { valueCode: "GREEN_TEA", label: "Trà xanh", displayOrder: 2 }
                ]
            },
            {
                attributeCode: "FLAVOR",
                label: "Hương vị",
                displayOrder: 2,
                selectionKind: "ENUM_MULTI",
                maxSelections: 2,
                values: [
                    { valueCode: "PEACH", label: "Hương đào", displayOrder: 1 },
                    { valueCode: "FLORAL", label: "Hương hoa", displayOrder: 2 }
                ]
            },
            {
                attributeCode: "ADDED_SWEETNESS",
                label: "Độ ngọt bổ sung",
                displayOrder: 3,
                selectionKind: "ORDINAL_SINGLE",
                maxSelections: 1,
                allowsNotApplicable: true,
                values: [
                    { valueCode: "LOW", label: "Ngọt nhẹ", displayOrder: 1 }
                ]
            }
        ]
    }
};

function makeSurvey(overrides: Partial<TasteSurvey> = {}): TasteSurvey {
    return {
        id: "survey-1",
        customerId: "customer-1",
        sessionId: "session-1",
        originInvoiceId: "invoice-1",
        status: "SUBMITTED",
        rowVersion: 1,
        taxonomyVersion: v4Taxonomy.versionCode,
        taxonomySha256: v4Taxonomy.manifestSha256,
        submittedAt: "2026-12-20T10:00:00Z",
        criteria: {
            hardGroups: [{ attribute: "TEA_TYPE", allowedValues: ["HERBAL"] }],
            softGroups: [{ attribute: "FLAVOR", priorities: [{ value: "PEACH", weight: 1 }] }],
            notApplicableAttributes: ["ADDED_SWEETNESS"]
        },
        ...overrides
    };
}

function renderEntry(survey: TasteSurvey, current?: TasteTaxonomy, cachedRelease?: TasteTaxonomy) {
    const queryClient = new QueryClient({
        defaultOptions: { queries: { retry: false } }
    });
    if (cachedRelease) queryClient.setQueryData(
        ["taste-taxonomy-release", survey.taxonomyVersion, survey.taxonomySha256], cachedRelease
    );
    return renderToStaticMarkup(
        createElement(
            QueryClientProvider,
            { client: queryClient },
            createElement(TasteSurveyHistoryEntry, { survey, current })
        )
    );
}

describe("Taste survey Vietnamese history rendering", () => {
    it("renders Vietnamese labels for required, preferred, and not-applicable groups", () => {
        const html = renderEntry(makeSurvey(), v4Taxonomy);

        expect(html).toContain("Tiêu chí bắt buộc");
        expect(html).toContain("Nhóm trà");
        expect(html).toContain("Trà thảo mộc");
        expect(html).toContain("Tiêu chí ưu tiên");
        expect(html).toContain("Hương vị");
        expect(html).toContain("Hương đào");
        expect(html).toContain("Không áp dụng:");
        expect(html).toContain("Độ ngọt bổ sung");
        expect(html).not.toContain("TEA_TYPE");
        expect(html).not.toContain("HERBAL");
        expect(html).not.toContain("FLAVOR");
        expect(html).not.toContain("PEACH");
    });

    it("shows an explicit untranslated notice for unknown attributes and values", () => {
        const html = renderEntry(
            makeSurvey({
                criteria: {
                    hardGroups: [
                        { attribute: "LEGACY_ATTR", allowedValues: ["LEGACY_VAL"] },
                        { attribute: "TEA_TYPE", allowedValues: ["UNKNOWN_TEA"] }
                    ],
                    softGroups: [],
                    notApplicableAttributes: ["OLD_NA_ATTR"]
                }
            }),
            v4Taxonomy
        );

        expect(html).not.toContain("LEGACY_ATTR");
        expect(html).not.toContain("LEGACY_VAL");
        expect(html).toContain("Nhóm trà");
        expect(html).not.toContain("UNKNOWN_TEA");
        expect(html).not.toContain("OLD_NA_ATTR");
    });

    it("renders the v3 release labels, including all reported codes, independently of v4", () => {
        const source = JSON.parse(readFileSync(resolve(process.cwd(),
            "../services/Catalog-Service/src/main/resources/taste-taxonomies/hvtra-tea-v3.draft.json"), "utf8"));
        const v3: TasteTaxonomy = { ...source, state: "RETIRED", current: false, manifestSha256: "3".repeat(64) };
        const survey = makeSurvey({ taxonomyVersion: v3.versionCode, taxonomySha256: v3.manifestSha256,
            criteria: { hardGroups: [
                { attribute: "AFTERTASTE_CHARACTER", allowedValues: ["CLEAN"] },
                { attribute: "ADDED_SWEETNESS", allowedValues: ["LOW"] },
                { attribute: "TEA_TYPE", allowedValues: ["HERBAL"] }
            ], softGroups: [{ attribute: "FLAVOR", priorities: [{ value: "PEACH", weight: 1 }] }] }
        });
        const html = renderEntry(survey, v4Taxonomy, v3);
        for (const label of ["Tính chất hậu vị", "Hậu vị thanh", "Độ ngọt bổ sung", "Nhẹ", "Hương đào", "Trà thảo mộc"])
            expect(html).toContain(label);
        expect(html).not.toContain("Ngọt nhẹ");
        expect(html).not.toContain("AFTERTASTE_CHARACTER");
    });

    it("rejects cached release labels with the wrong digest", () => {
        const html = renderEntry(makeSurvey({ taxonomySha256: "5".repeat(64) }), undefined, v4Taxonomy);
        expect(html).not.toContain("Trà thảo mộc");
        expect(html).toContain("chưa có nhãn gốc");
    });

    it("falls back safely when survey taxonomy differs from current release", () => {
        const html = renderEntry(
            makeSurvey({
                taxonomyVersion: "hvtra-tea-v3",
                taxonomySha256: "3".repeat(64)
            }),
            v4Taxonomy
        );

        expect(html).toContain("Đang tải nhãn khẩu vị gốc");
        expect(html).not.toContain("TEA_TYPE");
        expect(html).not.toContain("HERBAL");
        expect(html).not.toContain("FLAVOR");
        expect(html).not.toContain("PEACH");
    });

    it("ensures both CustomerTasteSurveyPage and InvoiceTasteSurvey reuse TasteSurveyHistoryEntry and keep contracts clean", () => {
        const pageSource = readFileSync(
            resolve(process.cwd(), "src/features/customer/pages/CustomerTasteSurveyPage.tsx"),
            "utf8"
        );
        const invoiceSource = readFileSync(
            resolve(process.cwd(), "src/features/customer/components/InvoiceTasteSurvey.tsx"),
            "utf8"
        );
        const dialogSource = readFileSync(
            resolve(process.cwd(), "src/features/customer/components/CustomerTasteSurveyDialog.tsx"),
            "utf8"
        );

        // Both reuse shared Vietnamese history entry component instead of printing raw attribute/value strings.
        expect(pageSource).toContain("TasteSurveyHistoryEntry");
        expect(pageSource).not.toContain("g.allowedValues.join");
        expect(pageSource).not.toContain("origin_invoice_id");
        expect(pageSource).toContain('queryKey: ["customer-survey-history-page", selectedCustomer?.id, historyPage]');
        expect(pageSource).toContain("setHistoryPage(0)");
        expect(pageSource).toContain("historyError");
        expect(pageSource).toContain("Trang trước");
        expect(pageSource).toContain("Trang sau");

        expect(invoiceSource).toContain("TasteSurveyHistoryEntry");
        expect(invoiceSource).not.toContain("group.allowedValues.join");
        expect(invoiceSource).toContain("tasteSurveyApi.submit");

        // Dialog keeps strict invoice requirement (no fake invoice ID) and does not block save on NO_MATCH.
        expect(dialogSource).toContain('const originInvoiceId = invoiceId ?? localInvoiceId;');
        expect(dialogSource).toContain('if (!originInvoiceId) throw new Error("Không xác định được hóa đơn hiện tại.");');
        expect(dialogSource).not.toContain("NO_MATCH");
    });
});
