import { Upload } from "lucide-react";
import { Button } from "../../../components/ui/Button";

interface ExcelUploadFieldsProps {
    selectedFile: File | null;
    uploading: boolean;
    accept?: string;
    onFileChange(file: File | null): void;
    onUpload(): void;
}

export function ExcelUploadFields({
    selectedFile, uploading, accept = ".xlsx,.xls", onFileChange, onUpload
}: ExcelUploadFieldsProps) {
    return (
        <>
            <label className="grid gap-1.5">
                <span className="text-xs font-bold text-[#536078]">Chọn file Excel (.xlsx)</span>
                <input
                    accept={accept}
                    className="h-10 w-full rounded-xl border border-pos-border bg-white px-3 text-sm outline-none file:mr-3 file:h-full file:rounded-lg file:border-0 file:bg-[#eaf7ec] file:px-3 file:text-sm file:font-bold file:text-[#159734]"
                    disabled={uploading}
                    onChange={(event) => onFileChange(event.target.files?.[0] ?? null)}
                    type="file"
                />
            </label>

            <div className="flex justify-end">
                <Button disabled={!selectedFile || uploading} onClick={onUpload} variant="primary">
                    <Upload size={16} aria-hidden="true" />
                    {uploading ? "Đang tải lên & phân tích..." : "Tải lên & Phân tích"}
                </Button>
            </div>
        </>
    );
}
