(() => {
  const port = window.DailyAndroidPort;
  if (window.top !== window || !port || window.DailyAndroid) {
    return;
  }

  const send = (name, payload) =>
    port.postMessage(
      JSON.stringify({ name, payload: JSON.stringify(payload ?? null) }),
    );
  const handlers = new Set([__HANDLERS__]);

  Object.defineProperty(window, 'DailyAndroid', {
    value: Object.freeze({
      version: __VERSION__,
      // The payload is JSON already, as the web layer's contract has it.
      postMessage: (name, payload) =>
        port.postMessage(JSON.stringify({ name, payload: payload ?? 'null' })),
      supports: (name) => handlers.has(name),
    }),
  });

  // WebView has no Web Share. Files are left out, so the page falls back to
  // a download for those.
  if (!navigator.share) {
    const canShare = (data) =>
      !!data && !data.files?.length && !!(data.url || data.text || data.title);
    Object.defineProperties(Navigator.prototype, {
      canShare: { value: canShare, configurable: true, writable: true },
      share: {
        value: async (data) => {
          if (!canShare(data)) {
            throw new TypeError('Nothing to share');
          }
          send('share', {
            title: data.title,
            text: data.text,
            url: data.url && new URL(data.url, document.baseURI).href,
          });
        },
        configurable: true,
        writable: true,
      },
    });
  }

  // A blob download reaches the app without its file name or its bytes.
  const pendingNames = new Map();
  document.addEventListener(
    'click',
    (event) => {
      const link = event.target?.closest?.('a[download]');
      if (link?.href.startsWith('blob:')) {
        pendingNames.set(link.href, link.download);
      }
    },
    true,
  );
  const click = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function patchedClick() {
    // Links clicked from script are often never in the document.
    if (this.download && this.href.startsWith('blob:')) {
      pendingNames.set(this.href, this.download);
      // Read now: the page may revoke the URL right after the click.
      window.__dailySaveBlob(this.href);
      return undefined;
    }
    return click.call(this);
  };
  Object.defineProperty(window, '__dailySaveBlob', {
    value: async (url) => {
      const name = pendingNames.get(url) || 'download';
      pendingNames.delete(url);
      try {
        const blob = await (await fetch(url)).blob();
        const reader = new FileReader();
        reader.onload = () =>
          send('save-file', {
            name,
            type: blob.type,
            data: String(reader.result).split(',')[1] ?? '',
          });
        reader.readAsDataURL(blob);
      } catch {
        send('save-file', { name });
      }
    },
  });

  // A field focused by script gets no keyboard from a web view. The app shows
  // it where that is what the member asked for (see LauncherActivity).
  document.addEventListener('focusin', ({ target }) => {
    if (target.matches?.('input, textarea, [contenteditable="true"]')) {
      send('field-focused');
    }
  });

  // The page's color, for the system bars around it; the height of its fixed
  // top block, for the refresh spinner below it.
  const probe = () => {
    const opaque = (value) =>
      value && value !== 'transparent' && !/,\s*0\)$/.test(value);
    const body = document.body
      ? getComputedStyle(document.body).backgroundColor
      : '';
    const root = getComputedStyle(document.documentElement).backgroundColor;
    const color = [body, root].find(opaque);
    const match = color?.match(/^rgba?\((\d+),\s*(\d+),\s*(\d+)/);
    return {
      color: match ? match.slice(1, 4).map(Number) : null,
      topChrome:
        parseFloat(
          document.documentElement.style.getPropertyValue('--shell-top'),
        ) || 0,
    };
  };
  let last = '';
  const publish = () => {
    const look = probe();
    const key = JSON.stringify(look);
    if (key !== last) {
      last = key;
      send('page-look', look);
    }
  };
  const start = () => {
    new MutationObserver(() => requestAnimationFrame(publish)).observe(
      document.documentElement,
      { attributes: true, attributeFilter: ['class', 'style'] },
    );
    publish();
  };
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', start, { once: true });
  } else {
    start();
  }
  window.addEventListener('load', publish);
})();
