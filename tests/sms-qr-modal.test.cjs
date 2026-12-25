const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const source = fs.readFileSync(require.resolve('../core/cmd/hongguotv/ui/app.js'), 'utf8');
const functions = source.slice(source.indexOf('  function openSmsQR('),
  source.indexOf("  document.getElementById('account-sms-qr').addEventListener"));

function element(id, classes = []) {
  const names = new Set(classes), attributes = {};
  return { id, get src() { return attributes.src; }, set src(value) { attributes.src = value; }, classList: {
    add: name => names.add(name), remove: name => names.delete(name), contains: name => names.has(name)
  }, setAttribute(name, value) { attributes[name] = value; },
  getAttribute(name) { return attributes[name] || null; }, removeAttribute(name) { delete attributes[name]; } };
}

test('diagnostics keeps its reading entry focus', () => {
  const open = source.slice(source.indexOf('  function openPlayerOptions('), source.indexOf('  function seekTo('));
  const diagnostics = open.slice(open.indexOf("if (kind === 'diagnostics')"), open.indexOf('    var video ='));
  assert.match(diagnostics, /goFocus\(document\.getElementById\('player-diagnostics-scroll'\)\)/);
});

test('SMS QR opens the single-image dialog and restores focus to the verifier', () => {
  const nodes = {};
  for (const id of ['sms-qr-modal', 'sms-qr-modal-title', 'sms-qr-large', 'sms-qr-close', 'account-sms-qr']) nodes[id] = element(id);
  nodes['sms-qr-modal'].classList.add('is-hidden');
  const focus = [];
  const c = vm.createContext({ smsQRModalOpen: false, smsQRReturnFocus: null,
    document: { getElementById: id => nodes[id] },
    goFocus: node => focus.push(node), focusables: () => [nodes['account-sms-qr']],
    firstContentFocus() { throw new Error('Must restore the SMS verification entry'); }
  });
  vm.runInContext(functions, c);
  const smsImage = element('sms-qr');
  smsImage.setAttribute('src', 'data:image/png;base64,fixture');
  smsImage.alt = '短信二维码';
  c.openSmsQR(nodes['account-sms-qr'], smsImage, '扫码填写短信');
  assert.equal(c.smsQRModalOpen, true);
  assert.equal(nodes['sms-qr-large'].getAttribute('src'), 'data:image/png;base64,fixture');
  assert.equal(nodes['sms-qr-modal-title'].textContent, '扫码填写短信');
  assert.equal(focus.at(-1), nodes['sms-qr-close']);
  c.closeSmsQR();
  assert.equal(c.smsQRModalOpen, false);
  assert.equal(nodes['sms-qr-large'].getAttribute('src'), null);
  assert.equal(focus.at(-1), nodes['account-sms-qr']);
});
