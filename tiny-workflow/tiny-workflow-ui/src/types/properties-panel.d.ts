declare module '@bpmn-io/properties-panel' {
  export const Group: any
  export const TextFieldEntry: any
  export const SelectEntry: any
  export const isTextFieldEntryEdited: any
  export const isSelectEntryEdited: any
}

/**
 * properties-panel 内置的 Preact 运行时（bpmn-js-properties-panel 官方 provider 也用它）。
 * 这里只声明自定义 entry 用到的最小子集：createElement(h) 与三个 hooks。
 * 返回值统一按 VNode 处理，避免把第三方内部类型泄漏进业务代码。
 */
declare module '@bpmn-io/properties-panel/preact' {
  export const h: (
    type: unknown,
    props?: Record<string, unknown> | null,
    ...children: unknown[]
  ) => unknown
  export const createElement: typeof h
  export const Fragment: unknown
}

declare module '@bpmn-io/properties-panel/preact/hooks' {
  export function useState<T>(initial: T | (() => T)): [T, (value: T | ((previous: T) => T)) => void]
  export function useRef<T>(initial: T): { current: T }
  export function useEffect(effect: () => void | (() => void), dependencies?: unknown[]): void
  export function useCallback<T>(callback: T, dependencies?: unknown[]): T
}
