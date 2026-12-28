// Turns HTML into a PDF with Gotenberg, in JSON both ways, because the engine's http-connector can
// send no multipart and would break a binary answer. The contract is openapi.json; after a change
// re-import it into patchbay/packages/20-core-pdf/.

const express = require('express');
const { log } = require('./gelf');

const GOTENBERG_URL = process.env.GOTENBERG_URL || 'http://gotenberg:3000';
const PORT = Number(process.env.PORT || 8088);

const app = express();
app.use(express.json({ limit: '5mb' }));

app.get('/health', (_req, res) => res.json({ ok: true }));

app.post('/render', async (req, res) => {
  const { html, filename } = req.body || {};
  if (typeof html !== 'string' || !html.length) {
    return res.status(400).json({ error: 'html is required' });
  }
  const outName = typeof filename === 'string' && filename.length ? filename : 'document.pdf';

  // Gotenberg wants a part named "files" with the file name index.html.
  const form = new FormData();
  form.set('files', new Blob([html], { type: 'text/html' }), 'index.html');
  form.set('paperWidth', '210mm');
  form.set('paperHeight', '297mm');

  let upstream;
  try {
    upstream = await fetch(`${GOTENBERG_URL}/forms/chromium/convert/html`, {
      method: 'POST',
      body: form,
    });
  } catch (err) {
    log.error(`gotenberg unreachable: ${String(err)}`, { filename: outName });
    return res.status(502).json({ error: 'gotenberg unreachable', detail: String(err) });
  }
  if (!upstream.ok) {
    const text = await upstream.text().catch(() => '');
    log.error(`gotenberg returned ${upstream.status}`, { filename: outName, detail: text });
    return res.status(502).json({ error: 'gotenberg failed', status: upstream.status, detail: text });
  }

  const pdfBytes = Buffer.from(await upstream.arrayBuffer());
  log.info(`rendered ${outName}`, { filename: outName, bytes: pdfBytes.length });
  res.json({ filename: outName, base64: pdfBytes.toString('base64') });
});

app.listen(PORT, () => {
  log.info(`pdf-renderer listening on :${PORT}`, { gotenberg: GOTENBERG_URL, graylog: log.target });
});
