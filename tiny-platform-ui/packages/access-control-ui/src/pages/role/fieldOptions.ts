export function fieldOptions(view: { readableFields?: string[]; writableFields?: string[]; fieldLabels?: Record<string,string> }, kind: 'readableFields' | 'writableFields') {
  return (view[kind] || []).map(value => ({ value, label: view.fieldLabels?.[value] || value }))
}
