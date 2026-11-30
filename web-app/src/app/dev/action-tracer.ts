/*
 * Chỉ dùng khi dev (giống log BinderImpl/AbstractExecution bên ZK):
 * bấm nút / submit form thì in ra console hàm xử lý, component khai báo hàm đó,
 * file nguồn và Page đang đứng. Đọc React fiber nội bộ nên không dùng ở production.
 */

interface Fiber {
  type: unknown;
  return: Fiber | null;
  child: Fiber | null;
  sibling: Fiber | null;
  memoizedProps: Record<string, unknown> | null;
  _debugOwner?: Fiber | null;
  _debugStack?: Error | null;
}

const GREEN = "color:#159734;font-weight:bold";
const GRAY = "color:#888";

const HANDLER_PROPS: Record<string, string[]> = {
  click: ["onClick", "onClickCapture", "onMouseDown", "onPointerDown"],
  submit: ["onSubmit"],
};

function getFiber(node: EventTarget | null): Fiber | null {
  let el = node instanceof Node ? node : null;
  while (el) {
    const key = Object.keys(el).find(k => k.startsWith("__reactFiber$"));
    if (key) return (el as unknown as Record<string, Fiber>)[key];
    el = el.parentNode;
  }
  return null;
}

function componentName(fiber: Fiber): string | null {
  type Named = { displayName?: string; name?: string; render?: { name?: string }; type?: { name?: string } };
  const t = fiber.type;
  if (typeof t === "function") {
    const fn = t as Named;
    return fn.displayName || fn.name || "Anonymous";
  }
  if (t && typeof t === "object") {
    const o = t as Named;
    return o.displayName || o.render?.name || o.type?.name || null;
  }
  return null;
}

/** Lấy đường dẫn src/... từ stack mà React 19 lưu lúc tạo JSX. */
function sourceFile(fiber: Fiber | null | undefined): string | null {
  const stack = fiber?._debugStack?.stack;
  if (!stack) return null;
  for (const line of stack.split("\n")) {
    const m = line.match(/\/(src\/[^?:)\s]+\.[jt]sx?)/);
    if (m && !line.includes("node_modules")) return m[1];
  }
  return null;
}

/** File của chính component: lấy từ JSX con do component đó render ra. */
function ownFile(component: Fiber): string | null {
  const queue: Fiber[] = component.child ? [component.child] : [];
  for (let i = 0; i < queue.length && i < 200; i++) {
    const f = queue[i];
    if (f._debugOwner === component) {
      const file = sourceFile(f);
      if (file) return file;
    }
    if (f.child) queue.push(f.child);
    if (f.sibling) queue.push(f.sibling);
  }
  return null;
}

function trace(event: Event): void {
  const props = HANDLER_PROPS[event.type];
  let fiber = getFiber(event.target);
  if (!props || !fiber) return;

  // 1. Fiber gần nhất có gắn handler.
  let handler: ((...args: unknown[]) => unknown) | null = null;
  let propName = "";
  for (; fiber && !handler; fiber = fiber.return) {
    for (const p of props) {
      const v = fiber.memoizedProps?.[p];
      if (typeof v === "function") {
        handler = v as (...args: unknown[]) => unknown;
        propName = p;
        break;
      }
    }
    if (handler) break;
  }
  if (!fiber || !handler) return;

  // 2. Đi lên tới fiber ngoài cùng vẫn nhận đúng hàm đó qua props
  //    -> nơi viết JSX của nó chính là component khai báo handler.
  let outer = fiber;
  const chain: string[] = [];
  let page: Fiber | null = null;
  for (let f: Fiber | null = fiber; f; f = f.return) {
    const name = componentName(f);
    if (name) {
      chain.push(name);
      if (!page && name.endsWith("Page")) page = f;
    }
    if (f.memoizedProps && Object.values(f.memoizedProps).includes(handler)) outer = f;
  }

  let owner = outer._debugOwner ?? null;
  if (!owner) for (let f = outer.return; f && !owner; f = f.return) if (componentName(f)) owner = f;

  const fnName = handler.name || "(arrow function inline)";
  const ownerName = owner ? componentName(owner) : "?";
  const file = sourceFile(outer) ?? (owner ? ownFile(owner) : null);
  const label = (event.target instanceof HTMLElement ? event.target.closest("button,a,[role=button],form")?.textContent : "")
    ?.trim().slice(0, 40);

  console.groupCollapsed(`%c[${event.type}] ${ownerName} || function press: ${fnName}%c  "${label ?? ""}"`, GREEN, GRAY);
  console.log("Handler   :", handler, `(prop ${propName})`);
  console.log("Component :", ownerName, file ? `→ ${file}` : "");
  if (page) console.log("Page      :", componentName(page), ownFile(page) ? `→ ${ownFile(page)}` : "");
  console.log("Cây       :", chain.slice(0, 8).reverse().join(" > "));
  console.log("Route     :", location.pathname + location.search);
  console.groupEnd();
}

let installed = false;

export function installActionTracer(): void {
  if (installed) return;
  installed = true;
  for (const type of Object.keys(HANDLER_PROPS)) {
    document.addEventListener(type, e => { try { trace(e); } catch { /* chỉ là log dev */ } }, true);
  }

  // Tương đương "ZUL: uri": in route mỗi khi đổi trang.
  let last = "";
  const logRoute = () => {
    if (location.pathname === last) return;
    last = location.pathname;
    console.log(`%cROUTE: ${last}`, GREEN);
  };
  for (const m of ["pushState", "replaceState"] as const) {
    const orig = history[m].bind(history);
    history[m] = (...args: Parameters<History["pushState"]>) => { orig(...args); logRoute(); };
  }
  window.addEventListener("popstate", logRoute);
  logRoute();
}
