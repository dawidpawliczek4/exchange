import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { DOMWrapper, flushPromises, mount, type VueWrapper } from '@vue/test-utils'

const api = vi.hoisted(() => ({
  balances: vi.fn<() => Promise<unknown>>(),
  book: vi.fn<() => Promise<unknown>>(),
  cancelOrder: vi.fn<() => Promise<unknown>>(),
  candles: vi.fn<() => Promise<unknown>>(),
  deposit: vi.fn<() => Promise<unknown>>(),
  orders: vi.fn<() => Promise<unknown>>(),
  postOrder: vi.fn<() => Promise<unknown>>(),
}))
const bookSide = vi.hoisted(() => ({ height: 160 }))
const { push } = vi.hoisted(() => ({ push: vi.fn<(to: string) => Promise<void>>() }))

vi.mock('@/shared/generated', () => api)
vi.mock('vue-router', async (original) => ({
  ...(await original<typeof import('vue-router')>()),
  useRouter: () => ({ push }),
}))
vi.mock('@/auth/store', async () => {
  const { reactive } = await import('vue')
  const auth = reactive({ isAuthenticated: false })
  return { useAuthStore: () => auth }
})
vi.mock('lightweight-charts', () => ({
  CandlestickSeries: {},
  createChart: () => ({
    addSeries: () => ({ setData: () => undefined, update: () => undefined }),
    remove: () => undefined,
  }),
}))
vi.mock('@vueuse/core', async (original) => {
  const { onMounted, ref } = await import('vue')
  return {
    ...(await original<typeof import('@vueuse/core')>()),
    useElementSize: () => ({ width: ref(300), height: ref(bookSide.height) }),
    useWebSocket: (_: string, options: { onConnected: () => void }) => {
      onMounted(options.onConnected)
      return { status: ref('OPEN') }
    },
  }
})

import { useAuthStore } from '@/auth/store'
import MarketView from './MarketView.vue'

const SEVERAL_POLLS_MS = 10_000

const auth = useAuthStore() as unknown as { isAuthenticated: boolean }
let wrapper: VueWrapper

async function render(authenticated: boolean) {
  auth.isAuthenticated = authenticated
  wrapper = mount(MarketView, {
    global: {
      stubs: {
        RouterLink: true,
        ResizablePanelGroup: { template: '<div><slot /></div>' },
        ResizablePanel: { template: '<div><slot /></div>' },
        ResizableHandle: true,
      },
    },
  })
  await flushPromises()
}

function orderForm() {
  return wrapper.get('form')
}

function depositButton() {
  return wrapper.findAll('button').find((button) => button.text() === 'Deposit')
}

function depositDialog() {
  return new DOMWrapper(document.body).find('[role="dialog"]')
}

describe('MarketView', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.resetAllMocks()
    bookSide.height = 160
    api.balances.mockResolvedValue({
      data: { balances: { QUOTE: { available: 7500, reserved: 250 } } },
    })
    api.book.mockResolvedValue({ data: { seq: 1, bids: [{ price: 99, quantity: 5 }], asks: [] } })
    api.candles.mockResolvedValue({ data: [] })
    api.orders.mockResolvedValue({ data: [] })
    api.postOrder.mockResolvedValue({ data: { clientOrderId: 1 } })
  })

  afterEach(() => {
    wrapper.unmount()
    vi.useRealTimers()
  })

  it('shows a guest the market without asking for private data', async () => {
    await render(false)
    await vi.advanceTimersByTimeAsync(SEVERAL_POLLS_MS)

    expect(api.candles).toHaveBeenCalled()
    expect(wrapper.text()).toContain('99')
    expect(wrapper.text()).toContain('to see your orders')
    expect(wrapper.text()).not.toContain('Balances')
    expect(depositButton()).toBeUndefined()
    expect(api.balances).not.toHaveBeenCalled()
    expect(api.orders).not.toHaveBeenCalled()
  })

  it('sends a guest who submits an order to login', async () => {
    await render(false)
    expect(orderForm().get('button[type="submit"]').text()).toBe('Sign in to trade')

    await orderForm().trigger('submit')
    await flushPromises()

    expect(push).toHaveBeenCalledWith('/login')
    expect(api.postOrder).not.toHaveBeenCalled()
  })

  it('shows a signed-in user their account and places their order', async () => {
    await render(true)

    expect(wrapper.text()).toContain('7,500')
    expect(wrapper.text()).toContain('250 reserved')
    expect(wrapper.text()).toContain('No orders yet')

    await orderForm().trigger('submit')
    await flushPromises()

    expect(api.postOrder).toHaveBeenCalledTimes(1)
    expect(push).not.toHaveBeenCalled()
  })

  it('deposits from a dialog, closes it and refreshes the balances', async () => {
    api.deposit.mockResolvedValue({ data: { clientDepositId: 1 } })
    await render(true)
    api.balances.mockClear()

    await depositButton()!.trigger('click')
    await flushPromises()
    await depositDialog().get('#deposit-amount').setValue('500')
    await depositDialog().get('form').trigger('submit')
    await flushPromises()

    expect(api.deposit).toHaveBeenCalledExactlyOnceWith({ asset: 'BASE', quantity: 500 })
    expect(depositDialog().exists()).toBe(false)
    expect(api.balances).toHaveBeenCalledTimes(1)
  })

  it('keeps the deposit dialog open with the amount when the deposit fails', async () => {
    api.deposit.mockRejectedValue(new Error('offline'))
    await render(true)
    api.balances.mockClear()

    await depositButton()!.trigger('click')
    await flushPromises()
    await depositDialog().get('#deposit-amount').setValue('500')
    await depositDialog().get('form').trigger('submit')
    await flushPromises()

    expect(depositDialog().text()).toContain('Could not reach the server')
    expect(depositDialog().get<HTMLInputElement>('#deposit-amount').element.value).toBe('500')
    expect(api.balances).not.toHaveBeenCalled()
  })

  it('drops private data and stops polling on sign out', async () => {
    await render(true)

    auth.isAuthenticated = false
    await flushPromises()
    api.balances.mockClear()
    api.orders.mockClear()
    await vi.advanceTimersByTimeAsync(SEVERAL_POLLS_MS)

    expect(wrapper.text()).not.toContain('7,500')
    expect(wrapper.text()).toContain('to see your orders')
    expect(api.balances).not.toHaveBeenCalled()
    expect(api.orders).not.toHaveBeenCalled()
  })

  it('fills the height of the order book with levels and their totals', async () => {
    bookSide.height = 40
    api.book.mockResolvedValue({
      data: {
        seq: 1,
        bids: [
          { price: 99, quantity: 5 },
          { price: 98, quantity: 7 },
          { price: 97, quantity: 9 },
        ],
        asks: [],
      },
    })
    await render(false)

    const rows = wrapper.findAll('[data-testid="book-level"]')
    expect(rows.map((row) => row.findAll('span').map((cell) => cell.text()))).toEqual([
      ['99', '5', '5'],
      ['98', '7', '12'],
    ])
  })
})
