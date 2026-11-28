import { LayoutGrid, LogOut, RefreshCw } from "lucide-react";
import { useCallback, useEffect, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";

import { useAuth } from "../../../auth/auth-context";
import { HvtLogo } from "../../../components/shared/HvtLogo";
import { Button } from "../../../components/ui/Button";
import { SearchInput } from "../../../components/ui/SearchInput";
import {
  applicationColorClass,
  filterPortalApplications,
  resolvePortalTarget,
} from "../application-appearance";
import { ApplicationIcon } from "../ApplicationIcon";
import { portalApi, type PortalApplication } from "../services/portal.api";

type LoadState =
  | { status: "loading" }
  | { status: "error" }
  | { status: "ready"; applications: PortalApplication[] };

/** Màn chọn phân hệ sau đăng nhập: chỉ hiện phân hệ người dùng được cấp theo vai trò. */
export function PortalPage() {
  const navigate = useNavigate();
  const { displayName, username, roleLabel, logout } = useAuth();
  const [state, setState] = useState<LoadState>({ status: "loading" });
  const [keyword, setKeyword] = useState("");

  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    portalApi.myApplications()
      .then((applications) => {
        if (!cancelled) setState({ status: "ready", applications });
      })
      .catch(() => {
        if (!cancelled) setState({ status: "error" });
      });
    return () => {
      cancelled = true;
    };
  }, [attempt]);

  const load = useCallback(() => {
    setState({ status: "loading" });
    setAttempt((current) => current + 1);
  }, []);

  const applications = useMemo(
    () => (state.status === "ready" ? state.applications : []),
    [state],
  );
  const visible = useMemo(() => filterPortalApplications(applications, keyword), [applications, keyword]);

  function open(app: PortalApplication) {
    const target = resolvePortalTarget(app.homeUrl);
    if (target.kind === "internal") {
      navigate(target.path);
    } else if (target.kind === "external") {
      window.location.assign(target.url);
    }
  }

  const userLabel = displayName ?? username ?? "Người dùng";

  return (
    <main className="min-h-dvh bg-[#f7f8fb] text-[#172317]">
      <header className="border-b border-[#e8eef0] bg-white">
        <div className="mx-auto flex h-16 max-w-6xl items-center gap-4 px-4 sm:px-6">
          <HvtLogo compact />
          <div className="ml-auto flex items-center gap-3">
            <div className="hidden text-right sm:block">
              <strong className="block text-[13px] text-[#315f3c]">{userLabel}</strong>
              <span className="block text-[12px] text-[#5f7a66]">{roleLabel ?? "Người dùng"}</span>
            </div>
            <Button size="md" onClick={() => void logout()}>
              <LogOut size={16} aria-hidden="true" />
              Đăng xuất
            </Button>
          </div>
        </div>
      </header>

      <section className="mx-auto max-w-6xl px-4 py-6 sm:px-6 sm:py-8">
        <div className="rounded-2xl border border-[#edf0f4] bg-white p-5 shadow-[0_10px_30px_rgba(25,70,45,0.06)] sm:p-6">
          <div className="mb-6 flex flex-wrap items-center gap-3">
            <span className="grid size-8 place-items-center rounded-lg bg-[#159734] text-white">
              <LayoutGrid size={17} aria-hidden="true" />
            </span>
            <h1 className="text-lg font-bold text-[#172317]">Phân hệ nghiệp vụ</h1>
            <div className="ml-auto flex items-center gap-3">
              {applications.length > 6 ? (
                <SearchInput
                  value={keyword}
                  onChange={setKeyword}
                  placeholder="Tìm phân hệ"
                  controlSize="md"
                  className="w-56"
                />
              ) : null}
              {state.status === "ready" ? (
                <span className="text-[13px] text-[#5f6b7a]">
                  {visible.length}/{applications.length} phân hệ
                </span>
              ) : null}
            </div>
          </div>

          {state.status === "loading" ? (
            <p className="py-12 text-center text-sm font-semibold text-[#315f3c]">Đang tải phân hệ...</p>
          ) : null}

          {state.status === "error" ? (
            <div className="grid justify-items-center gap-3 py-12 text-center">
              <p className="text-sm text-[#5f6b7a]">Không tải được danh sách phân hệ.</p>
              <Button onClick={load}>
                <RefreshCw size={15} aria-hidden="true" />
                Thử lại
              </Button>
            </div>
          ) : null}

          {state.status === "ready" && applications.length === 0 ? (
            <p className="py-12 text-center text-sm text-[#5f6b7a]">
              Tài khoản của bạn chưa được cấp phân hệ nào. Vui lòng liên hệ quản trị hệ thống.
            </p>
          ) : null}

          {state.status === "ready" && applications.length > 0 && visible.length === 0 ? (
            <p className="py-12 text-center text-sm text-[#5f6b7a]">Không có phân hệ phù hợp.</p>
          ) : null}

          {visible.length > 0 ? (
            <ul className="grid grid-cols-2 gap-x-4 gap-y-8 sm:grid-cols-3 lg:grid-cols-5">
              {visible.map((app) => {
                return (
                  <li key={app.id}>
                    <button
                      type="button"
                      onClick={() => open(app)}
                      title={app.description ?? app.name}
                      className="group flex w-full flex-col items-center gap-3 rounded-xl px-2 py-3 text-center outline-none transition hover:bg-[#f4faf5] focus-visible:ring-2 focus-visible:ring-[#159734]"
                    >
                      <span
                        className={`grid size-14 place-items-center rounded-2xl text-white transition group-hover:-translate-y-0.5 ${applicationColorClass(app.color)}`}
                      >
                        <ApplicationIcon name={app.icon} size={26} />
                      </span>
                      <span className="text-[14px] font-medium leading-snug text-[#172317]">{app.name}</span>
                    </button>
                  </li>
                );
              })}
            </ul>
          ) : null}
        </div>
      </section>
    </main>
  );
}
