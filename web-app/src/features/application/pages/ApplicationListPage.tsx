import { CheckCircle2, PlusCircle, RefreshCw, X } from "lucide-react";
import { useCallback, useEffect, useMemo, useState } from "react";

import { Button, IconButton } from "@/components/ui/Button";
import { Dialog } from "@/components/ui/dialog";
import { SearchInput } from "@/components/ui/SearchInput";

import { DashboardListSkeleton } from "../../dashboard/components/DashboardStates";
import {
  InventoryEmptyState,
  InventoryErrorState,
  InventoryPageHeader,
} from "../../inventory/components/InventoryManagementComponents";
import {
  type ApplicationAction,
  ApplicationActionDialog,
  type ApplicationActionResult,
} from "../components/ApplicationActionDialog";
import { ApplicationDetailDrawer } from "../components/ApplicationDetailDrawer";
import { ApplicationFormDialog } from "../components/ApplicationFormDialog";
import { ApplicationSecretDialog } from "../components/ApplicationSecretDialog";
import { ApplicationTable } from "../components/ApplicationTable";
import { applicationApi, describeApplicationError } from "../services/application.api";
import type { ApplicationResponse, ApplicationSecretResponse } from "../types/application.types";
import { filterApplications } from "../utils/application.utils";

const NOTICE_TIMEOUT_MS = 5000;

/**
 * Quản lý phân hệ tích hợp (chỉ SUPER_ADMIN): đăng ký tài chính, kế toán... để dùng chung đăng nhập và gọi API HVTra.
 * Identity-Service tạo thông tin đăng nhập phía sau; quản trị viên không phải vào hệ thống đăng nhập.
 */
export function ApplicationListPage() {
  const [rows, setRows] = useState<ApplicationResponse[] | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [refreshToken, setRefreshToken] = useState(0);
  const [keyword, setKeyword] = useState("");
  const [selected, setSelected] = useState<ApplicationResponse | null>(null);
  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState<ApplicationResponse | null>(null);
  const [pending, setPending] = useState<{ application: ApplicationResponse; action: ApplicationAction } | null>(null);
  const [secret, setSecret] = useState<{ result: ApplicationSecretResponse; rotated: boolean } | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    applicationApi
      .list()
      .then((data) => {
        if (cancelled) return;
        setRows(data);
        setLoadError(null);
      })
      .catch((cause: unknown) => {
        if (!cancelled) setLoadError(describeApplicationError(cause, "Không thể tải danh sách phân hệ."));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [refreshToken]);

  useEffect(() => {
    if (!notice) return;
    const timer = window.setTimeout(() => setNotice(null), NOTICE_TIMEOUT_MS);
    return () => window.clearTimeout(timer);
  }, [notice]);

  const refresh = useCallback(() => {
    setLoading(true);
    setRefreshToken((value) => value + 1);
  }, []);

  const applySaved = useCallback(
    (saved: ApplicationResponse, message: string) => {
      setNotice(message);
      setSelected((current) => (current?.id === saved.id ? saved : current));
      refresh();
    },
    [refresh],
  );

  function handleActionDone(result: ApplicationActionResult) {
    setPending(null);
    if (result.action === "rotate-secret") {
      setSecret({ result: result.result, rotated: true });
      applySaved(result.result.application, `Đã cấp secret mới cho ${result.result.application.code}.`);
    } else if (result.action === "toggle-status") {
      applySaved(
        result.application,
        result.application.status === "ACTIVE"
          ? `Đã kích hoạt phân hệ ${result.application.code}.`
          : `Đã tạm khóa phân hệ ${result.application.code}.`,
      );
    } else {
      setSelected((current) => (current?.id === result.application.id ? null : current));
      setNotice(`Đã xóa phân hệ ${result.application.code}.`);
      refresh();
    }
  }

  const visibleRows = useMemo(() => filterApplications(rows ?? [], keyword), [rows, keyword]);
  const dialogOpen = creating || editing !== null || pending !== null || secret !== null;
  const openAction = useCallback(
    (application: ApplicationResponse, action: ApplicationAction) => setPending({ application, action }),
    [],
  );

  return (
    <section className="grid gap-5">
      <InventoryPageHeader
        actions={
          <>
            <Button aria-label="Làm mới dữ liệu" disabled={loading} onClick={refresh}>
              <RefreshCw className={loading ? "animate-spin" : ""} size={16} aria-hidden="true" />
              Làm mới
            </Button>
            <Button onClick={() => setCreating(true)} variant="primary">
              <PlusCircle size={16} aria-hidden="true" />
              Đăng ký phân hệ
            </Button>
          </>
        }
        description="Đăng ký hệ thống tài chính, kế toán... để dùng chung đăng nhập HVTra và được cấp quyền gọi API."
        eyebrow="Hệ thống / Phân hệ"
        title="Quản lý phân hệ"
      />

      {notice ? (
        <div
          className="flex items-center gap-2 rounded-xl border border-[#cfe8d5] bg-[#f1f8f4] px-4 py-2.5 text-sm font-bold text-[#1b6b35]"
          role="status"
        >
          <CheckCircle2 className="shrink-0" size={16} aria-hidden="true" />
          <span className="min-w-0 flex-1">{notice}</span>
          <IconButton aria-label="Đóng thông báo" onClick={() => setNotice(null)}>
            <X size={14} aria-hidden="true" />
          </IconButton>
        </div>
      ) : null}

      <div className="max-w-[420px]">
        <SearchInput
          controlSize="md"
          onChange={setKeyword}
          placeholder="Tìm theo mã hoặc tên phân hệ"
          value={keyword}
        />
      </div>

      {loadError && !rows ? (
        <InventoryErrorState message={loadError} onRetry={refresh} />
      ) : (
        <div className="min-w-0 overflow-hidden rounded-xl border border-[#e8eef0] bg-white shadow-pos-card">
          {loadError ? (
            <p className="border-b border-red-100 bg-red-50 px-4 py-2 text-xs font-bold text-red-700" role="alert">
              {loadError} Đang hiển thị dữ liệu của lần tải trước.
            </p>
          ) : null}
          {!rows ? (
            <div className="p-4">
              <DashboardListSkeleton rows={6} />
            </div>
          ) : visibleRows.length === 0 ? (
            <div className="p-4">
              <InventoryEmptyState
                action={
                  keyword.trim() ? (
                    <Button onClick={() => setKeyword("")} size="sm" variant="link">
                      Xóa tìm kiếm
                    </Button>
                  ) : (
                    <Button onClick={() => setCreating(true)} size="sm" variant="link">
                      Đăng ký phân hệ đầu tiên
                    </Button>
                  )
                }
                message={keyword.trim() ? "Không có phân hệ nào khớp." : "Chưa có phân hệ nào được đăng ký."}
              />
            </div>
          ) : (
            <div aria-busy={loading} className={loading ? "opacity-60 transition-opacity" : "transition-opacity"}>
              <ApplicationTable
                onAction={openAction}
                onEdit={setEditing}
                onSelect={setSelected}
                rows={visibleRows}
                selectedId={selected?.id ?? null}
              />
            </div>
          )}
        </div>
      )}

      <ApplicationDetailDrawer
        application={selected}
        escapeDisabled={dialogOpen}
        onAction={openAction}
        onClose={() => setSelected(null)}
        onEdit={setEditing}
      />

      <Dialog onOpenChange={setCreating} open={creating}>
        {creating ? (
          <ApplicationFormDialog
            onCancel={() => setCreating(false)}
            onCreated={(result) => {
              setCreating(false);
              setSecret({ result, rotated: false });
              setNotice(`Đã đăng ký phân hệ ${result.application.code}.`);
              refresh();
            }}
          />
        ) : null}
      </Dialog>

      <Dialog
        onOpenChange={(open) => {
          if (!open) setEditing(null);
        }}
        open={editing !== null}
      >
        {editing ? (
          <ApplicationFormDialog
            application={editing}
            key={editing.id}
            onCancel={() => setEditing(null)}
            onUpdated={(saved) => {
              setEditing(null);
              applySaved(saved, `Đã cập nhật phân hệ ${saved.code}.`);
            }}
          />
        ) : null}
      </Dialog>

      <Dialog
        onOpenChange={(open) => {
          if (!open) setPending(null);
        }}
        open={pending !== null}
      >
        {pending ? (
          <ApplicationActionDialog
            action={pending.action}
            application={pending.application}
            key={`${pending.application.id}-${pending.action}`}
            onCancel={() => setPending(null)}
            onDone={handleActionDone}
          />
        ) : null}
      </Dialog>

      {secret ? (
        <ApplicationSecretDialog onClose={() => setSecret(null)} result={secret.result} rotated={secret.rotated} />
      ) : null}
    </section>
  );
}
