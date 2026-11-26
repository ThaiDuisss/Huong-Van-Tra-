import { KeyRound, Lock, LockOpen, Pencil, Trash2 } from "lucide-react";
import { useState } from "react";

import { RowActionMenu } from "@/components/shared/RowActionMenu";
import { Table, TableCell, TableHead, TableHeaderCell, TableRow } from "@/components/ui/Table";

import type { ApplicationResponse } from "../types/application.types";
import type { ApplicationAction } from "./ApplicationActionDialog";
import { formatAccountDate } from "../../account/utils/account.utils";
import { ApplicationStatusBadge, ApplicationTypeBadge } from "./ApplicationBadges";

/** Cả dòng bấm được (và focus bằng bàn phím) để mở chi tiết; thao tác nằm trong menu ⋮. */
export function ApplicationTable({
  onAction,
  onEdit,
  onSelect,
  rows,
  selectedId,
}: {
  onAction: (row: ApplicationResponse, action: ApplicationAction) => void;
  onEdit: (row: ApplicationResponse) => void;
  onSelect: (row: ApplicationResponse) => void;
  rows: readonly ApplicationResponse[];
  selectedId: string | null;
}) {
  const [openMenuId, setOpenMenuId] = useState<string | null>(null);

  return (
    <div className="min-w-0 overflow-x-auto">
      <Table className="min-w-[980px]">
        <TableHead>
          <TableRow>
            <TableHeaderCell>Phân hệ</TableHeaderCell>
            <TableHeaderCell>Loại</TableHeaderCell>
            <TableHeaderCell>Trạng thái</TableHeaderCell>
            <TableHeaderCell>Đổi secret gần nhất</TableHeaderCell>
            <TableHeaderCell>Ngày tạo</TableHeaderCell>
            <TableHeaderCell className="text-right">Thao tác</TableHeaderCell>
          </TableRow>
        </TableHead>
        <tbody>
          {rows.map((row) => {
            const selected = row.id === selectedId;
            const active = row.status === "ACTIVE";
            return (
              <TableRow
                className={`cursor-pointer outline-none transition-colors focus-visible:bg-[#eef7f0] ${
                  selected ? "bg-[#eef7f0]" : "hover:bg-[#f8fbf8]"
                }`}
                key={row.id}
                onClick={() => onSelect(row)}
                onKeyDown={(event) => {
                  if (event.target !== event.currentTarget) return;
                  if (event.key === "Enter" || event.key === " ") {
                    event.preventDefault();
                    onSelect(row);
                  }
                }}
                tabIndex={0}
              >
                <TableCell>
                  <div className="grid">
                    <span className="font-bold text-[#172317]">{row.name}</span>
                    <span className="font-mono text-[12px] text-[#697684]">{row.code}</span>
                  </div>
                </TableCell>
                <TableCell>
                  <ApplicationTypeBadge serviceAccount={row.serviceAccount} type={row.type} />
                </TableCell>
                <TableCell>
                  <ApplicationStatusBadge status={row.status} />
                </TableCell>
                <TableCell className="whitespace-nowrap tabular-nums text-[#536078]">
                  {formatAccountDate(row.secretRotatedAt)}
                </TableCell>
                <TableCell className="whitespace-nowrap tabular-nums text-[#536078]">
                  {formatAccountDate(row.createdAt)}
                </TableCell>
                <TableCell className="text-right" onClick={(event) => event.stopPropagation()}>
                  <RowActionMenu
                    actions={[
                      { label: "Chỉnh sửa", icon: <Pencil size={15} aria-hidden="true" />, onSelect: () => onEdit(row) },
                      {
                        label: active ? "Tạm khóa" : "Kích hoạt",
                        icon: active ? <Lock size={15} aria-hidden="true" /> : <LockOpen size={15} aria-hidden="true" />,
                        onSelect: () => onAction(row, "toggle-status"),
                      },
                      {
                        label: "Cấp secret mới",
                        icon: <KeyRound size={15} aria-hidden="true" />,
                        onSelect: () => onAction(row, "rotate-secret"),
                      },
                      {
                        label: "Xóa phân hệ",
                        icon: <Trash2 size={15} aria-hidden="true" />,
                        onSelect: () => onAction(row, "delete"),
                        tone: "danger",
                      },
                    ]}
                    isOpen={openMenuId === row.id}
                    menuLabel={`Thao tác phân hệ ${row.code}`}
                    onOpenChange={(open) => setOpenMenuId(open ? row.id : null)}
                    triggerLabel={`Mở thao tác cho phân hệ ${row.code}`}
                  />
                </TableCell>
              </TableRow>
            );
          })}
        </tbody>
      </Table>
    </div>
  );
}
