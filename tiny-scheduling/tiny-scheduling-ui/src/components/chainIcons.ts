const paths = {
  delete: '<path d="M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15M10 10v7M14 10v7"/>',
  connect: '<path d="M4 20L20 4M10 4h10v10"/>',
  task: '<rect x="3" y="5" width="18" height="14" rx="3"/>',
  end: '<circle cx="12" cy="12" r="8" stroke-width="3"/>',
  edit: '<path d="M4 16L16 4l4 4L8 20H4v-4ZM13 7l4 4"/>',
  select: '<rect x="4" y="4" width="16" height="16" rx="1" stroke-dasharray="3 3"/>',
  hand: '<path d="M8 12V6a2 2 0 014 0v5-7a2 2 0 014 0v7-5a2 2 0 014 0v9c0 4-2 7-6 7h-2c-2 0-3-1-4-3l-4-6a2 2 0 013-2l3 3"/>',
}
export function chainIcon(name: keyof typeof paths): string {
  return `<svg aria-hidden="true" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">${paths[name]}</svg>`
}
