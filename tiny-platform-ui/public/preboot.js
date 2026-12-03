// Same-origin external script keeps recovery available under script-src 'self'.
;(function () {
  var failed = false
  var retry = document.getElementById('app-preboot-retry')
  if (retry) retry.addEventListener('click', function () { window.location.reload() })

  function show(message) {
    if (window.__TINY_APP_MOUNTED__) return
    var text = document.getElementById('app-preboot-text')
    if (!text) return
    text.textContent = message
    text.className = 'app-preboot__text app-preboot__text--slow'
    if (retry) retry.hidden = false
  }

  function fail() {
    if (window.__TINY_APP_MOUNTED__) return
    failed = true
    window.clearTimeout(timer)
    show('应用启动失败，启动资源可能已更新或加载异常。请重新加载；若仍失败，请检查网络或联系管理员。')
  }

  window.addEventListener('tiny:startup-error', fail)
  // Also handle failure to load the small startup entry itself.
  window.addEventListener('error', function (event) {
    var target = event.target
    // Vite replaces the entry script during production builds and drops its id.
    if (target && (target.id === 'app-startup' ||
      (target.tagName === 'SCRIPT' && target.type === 'module'))) fail()
  }, true)

  var timer = window.setTimeout(function () {
    if (!failed) show('应用启动超时，请重新加载重试；若仍失败，请检查网络或联系管理员。')
  }, 15000)
})()
