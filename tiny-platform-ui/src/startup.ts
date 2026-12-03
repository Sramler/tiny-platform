// A separate dynamic boundary catches failures anywhere in the entry dependency graph.
// Keep this entry free of static application imports so recovery remains available.
void import('./main').catch(() => {
  window.dispatchEvent(new Event('tiny:startup-error'))
})
