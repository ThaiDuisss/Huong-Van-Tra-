/*
 * Chỉ dùng khi dev (giống log BinderImpl/AbstractExecution bên ZK):
 * bấm nút / submit form thì in ra console hàm xử lý, component khai báo hàm đó,
 * file nguồn kèm dòng:cột trong file .tsx gốc và Page đang đứng. Đọc React fiber nội bộ nên không dùng ở production.
 *
 * Link bên phải mỗi dòng log luôn trỏ về file này (DevTools hiện chỗ gọi console.log); vị trí thật nằm ở tiêu đề
 * nhóm và dòng "File". Stack React là vị trí code đã biên dịch, nên dòng:cột được đổi qua source map inline của Vite.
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

/** Vị trí trong code ĐÃ BIÊN DỊCH (url module Vite + dòng/cột) lấy từ stack React 19 lưu lúc tạo JSX. */
interface Frame {
  url: string;
  file: string;
  line: number;
  column: number;
}

function jsxFrame(fiber: Fiber | null | undefined): Frame | null {
  const stack = fiber?._debugStack?.stack;
  if (!stack) return null;
  for (const line of stack.split("\n")) {
    if (line.includes("node_modules")) continue;
    const m = line.match(/(https?:\/\/[^\s()]+?\/(src\/[^\s()?:]+\.[jt]sx?)(?:\?[^\s():]*)?):(\d+):(\d+)/);
    if (m) return { url: m[1], file: m[2], line: Number(m[3]), column: Number(m[4]) };
  }
  return null;
}

/** Lấy đường dẫn src/... từ stack mà React 19 lưu lúc tạo JSX. */
function sourceFile(fiber: Fiber | null | undefined): string | null {
  return jsxFrame(fiber)?.file ?? null;
}

// ---------- Đổi dòng/cột đã biên dịch về file gốc bằng source map inline của Vite ----------

const BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

/** mappings[dòng sinh ra] = [cột sinh ra, dòng gốc, cột gốc][] (đều tính từ 0). */
type Mappings = number[][][];

function decodeMappings(mappings: string): Mappings {
  const result: Mappings = [];
  let srcLine = 0;
  let srcCol = 0;
  let srcIndex = 0;
  for (const lineText of mappings.split(";")) {
    const segments: number[][] = [];
    let genCol = 0;
    for (const segment of lineText.split(",")) {
      if (!segment) continue;
      const values: number[] = [];
      let value = 0;
      let shift = 0;
      for (const ch of segment) {
        const digit = BASE64.indexOf(ch);
        value += (digit & 31) << shift;
        if (digit & 32) {
          shift += 5;
        } else {
          values.push(value & 1 ? -(value >> 1) : value >> 1);
          value = 0;
          shift = 0;
        }
      }
      genCol += values[0];
      if (values.length >= 4) {
        srcIndex += values[1];
        srcLine += values[2];
        srcCol += values[3];
        if (srcIndex === 0) segments.push([genCol, srcLine, srcCol]);
      }
    }
    result.push(segments);
  }
  return result;
}

const mapCache = new Map<string, Promise<Mappings | null>>();

function loadMappings(url: string): Promise<Mappings | null> {
  let cached = mapCache.get(url);
  if (!cached) {
    cached = fetch(url)
      .then(response => response.text())
      .then(code => {
        const m = code.match(/sourceMappingURL=data:application\/json;(?:charset=utf-8;)?base64,([A-Za-z0-9+/=]+)/);
        if (!m) return null;
        const map = JSON.parse(new TextDecoder().decode(Uint8Array.from(atob(m[1]), c => c.charCodeAt(0))));
        return typeof map.mappings === "string" ? decodeMappings(map.mappings) : null;
      })
      .catch(() => null);
    mapCache.set(url, cached);
  }
  return cached;
}

/** Dòng:cột (tính từ 1) trong file .tsx gốc; không đổi được thì null. */
async function originalPosition(frame: Frame): Promise<{ line: number; column: number } | null> {
  const mappings = await loadMappings(frame.url);
  const segments = mappings?.[frame.line - 1];
  if (!segments?.length) return null;
  let best: number[] | null = null;
  for (const segment of segments) {
    if (segment[0] <= frame.column - 1) best = segment;
    else break;
  }
  best ??= segments[0];
  return { line: best[1] + 1, column: best[2] + 1 };
}

/**
 * Link mở thẳng file ở IDE (JetBrains: REST của built-in server, cổng 63342). Đường dẫn tính từ gốc repo vì
 * web-app nằm ở thư mục web-app/ của project HVTra.
 */
const REPO_PREFIX = "web-app/";

function ideLink(file: string, line: number, column: number): string {
  return `http://localhost:63342/api/file/${REPO_PREFIX}${file}:${line}:${column}`;
}

/** Thân hàm rút gọn, để biết handler inline thật sự gọi gì (vd "() => open(app)"). */
function handlerPreview(handler: (...args: unknown[]) => unknown): string {
  const text = Function.prototype.toString.call(handler).replace(/\s+/g, " ").trim();
  return text.length > 90 ? `${text.slice(0, 87)}...` : text;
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
  // Chỗ viết JSX gắn handler (vd. <Button onClick={...}>): đúng dòng cần sửa.
  const frame = jsxFrame(outer);
  const file = frame?.file ?? (owner ? ownFile(owner) : null);
  const pageName = page ? componentName(page) : null;
  const pageFile = page ? ownFile(page) : null;
  const preview = handlerPreview(handler);
  const label = (event.target instanceof HTMLElement ? event.target.closest("button,a,[role=button],form")?.textContent : "")
    ?.trim().slice(0, 40);
  const route = location.pathname + location.search;
  const tree = chain.slice(0, 8).reverse().join(" > ");

  // Đọc fiber xong mới chờ source map: sau await React có thể đã render lại.
  void (frame ? originalPosition(frame) : Promise.resolve(null)).then(position => {
    const where = file ? `${file}${position ? `:${position.line}:${position.column}` : ""}` : "?";
    console.groupCollapsed(
      `%c[${event.type}] ${ownerName} → ${where}%c  ${fnName}  "${label ?? ""}"`, GREEN, GRAY);
    console.log("File      :", where);
    if (file && position) console.log("Mở IDE    :", ideLink(file, position.line, position.column));
    console.log("Handler   :", preview, `(prop ${propName})`);
    console.log("Hàm       :", handler, "← bấm vào để mở đúng chỗ khai báo trong Sources");
    if (pageName) console.log("Page      :", pageName, pageFile ? `→ ${pageFile}` : "");
    console.log("Cây       :", tree);
    console.log("Route     :", route);
    console.groupEnd();
  });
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
