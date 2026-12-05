import assert from 'node:assert/strict'
import { afterEach, test } from 'node:test'
import { createPinia } from 'pinia'
import { createRenderer, h, nextTick } from 'vue'
import { createI18n } from 'vue-i18n'
import PlatformCkerpRegistrationPanel from '../../src/components/platform/PlatformCkerpRegistrationPanel.vue'
import { zhCN } from '../../src/i18n/locales/zh-CN.ts'

function element(tag) {
  return { tag, props: {}, children: [] }
}

function remove(node) {
  if (node.parent) node.parent.children.splice(node.parent.children.indexOf(node), 1)
}

const renderer = createRenderer({
  createElement: element,
  createText: text => ({ text }),
  createComment: () => ({}),
  setText: (node, text) => { node.text = text },
  setElementText: (node, text) => { node.text = text; node.children = [] },
  patchProp: (node, name, previous, value) => { node.props[name] = value },
  insert: (node, parent, anchor) => {
    remove(node)
    node.parent = parent
    const index = anchor ? parent.children.indexOf(anchor) : parent.children.length
    parent.children.splice(index, 0, node)
  },
  remove,
  parentNode: node => node.parent,
  nextSibling: node => {
    const siblings = node.parent?.children ?? []
    return siblings[siblings.indexOf(node) + 1] ?? null
  }
})

const apps = []
const originalFetch = globalThis.fetch
afterEach(() => {
  apps.splice(0).forEach(app => app.unmount())
  globalThis.fetch = originalFetch
})

async function settle() {
  await new Promise(resolve => setImmediate(resolve))
  await nextTick()
}

function text(node) {
  return (node.text ?? '') + (node.children ?? []).map(text).join('')
}

function button(node) {
  return node.tag === 'button' ? node : node.children?.map(button).find(Boolean)
}

async function mount(respond) {
  const calls = []
  globalThis.fetch = async (url, options) => {
    calls.push({ url, ...options })
    return respond(options.method)
  }

  const root = element('root')
  const app = renderer.createApp({ render: () => h(PlatformCkerpRegistrationPanel, { tenantId: 'tenant-id' }) })
  app.use(createPinia())
  app.use(createI18n({ legacy: false, locale: 'zh-CN', messages: { 'zh-CN': zhCN } }))
  app.mount(root)
  apps.push(app)
  await settle()
  return { root, calls }
}

function registration(state) {
  return Response.json({ state, tenantCode: '998123001', tenantName: 'CKERP 测试租户' })
}

function failure(code, status) {
  return Response.json({ success: false, error: { code, messageKey: code, details: {} } }, { status })
}

test('registers the existing tenant code through one credentialed PUT and displays the receipt', async () => {
  const write = Promise.withResolvers()
  const { root, calls } = await mount(method => method === 'GET' ? registration('UNREGISTERED') : write.promise)
  assert.match(text(root), /待登记.*998123001/)
  assert.deepEqual(calls.map(call => call.method), ['GET'])
  const submit = button(root).props.onClick
  submit()
  submit()
  await nextTick()
  assert.equal(button(root).props.disabled, true)
  assert.deepEqual(calls.map(call => call.method), ['GET', 'PUT'])
  assert.equal(calls[1].url, '/api/v1/platform/tenants/tenant-id/ckerp-registration')
  assert.equal(calls[1].credentials, 'include')
  assert.equal(calls[1].body, undefined)
  write.resolve(registration('REGISTERED'))
  await settle()
  assert.match(text(root), /CKERP 已接收.*998123001/)
  assert.equal(button(root), undefined)
})

test('an unavailable status check retries the query without registering', async () => {
  let attempts = 0
  const { root, calls } = await mount(() => (++attempts === 1
    ? failure('CKERP_REGISTRATION_UNAVAILABLE', 503)
    : registration('UNREGISTERED')))
  assert.match(text(root), /暂时无法确认/)
  assert.equal(text(button(root)), '重新查询')
  button(root).props.onClick()
  await settle()
  assert.deepEqual(calls.map(call => call.method), ['GET', 'GET'])
  assert.equal(text(button(root)), '登记到 CKERP')
})

test('a lost receipt allows retry without billing or changing the original identity', async () => {
  let attempts = 0
  const { root, calls } = await mount(method => {
    if (method === 'GET') return registration('UNREGISTERED')
    return ++attempts === 1 ? failure('CKERP_REGISTRATION_UNAVAILABLE', 503) : registration('REGISTERED')
  })
  button(root).props.onClick()
  await settle()
  assert.equal(text(button(root)), '重试登记')
  button(root).props.onClick()
  await settle()
  assert.deepEqual(calls.map(call => call.method), ['GET', 'PUT', 'PUT'])
  assert.ok(calls.every(call => call.url === calls[0].url && call.body === undefined))
  assert.match(text(root), /CKERP 已接收.*998123001/)
})

test('disabled integration and denied access keep the action hidden', async () => {
  for (const [code, status] of [['CKERP_REGISTRATION_DISABLED', 503], ['FORBIDDEN', 403]]) {
    const { root, calls } = await mount(() => failure(code, status))
    assert.equal(text(root), '')
    assert.deepEqual(calls.map(call => call.method), ['GET'])
  }
})
