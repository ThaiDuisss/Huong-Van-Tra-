import { createElement } from "react";

import { applicationIcon } from "./application-appearance";

/** Icon của phân hệ theo khóa preset (khóa lạ dùng icon mặc định). */
export function ApplicationIcon({ name, size }: { name: string | null | undefined; size: number }) {
  return createElement(applicationIcon(name), { size, "aria-hidden": true });
}
