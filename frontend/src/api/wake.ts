import { toast } from 'vue-sonner'

/**
 * On free hosting the API sleeps when idle and needs a while to start. When it
 * lives on another host (VITE_API_BASE_URL is set), wait until it answers before
 * sending real requests, and tell the visitor why the page is waiting.
 */
const base = import.meta.env.VITE_API_BASE_URL as string | undefined
const NOTICE_ID = 'server-waking'
let ready: Promise<void> | null = null

async function isUp(): Promise<boolean> {
  try {
    const res = await fetch(`${base}/health`, { cache: 'no-store' })
    return res.ok && (await res.json()).status === 'UP'
  } catch {
    return false
  }
}

async function waitUntilUp() {
  const notice = setTimeout(() => {
    toast.loading('Starting the demo server. This can take a few minutes the first time.', {
      id: NOTICE_ID, duration: Infinity,
    })
  }, 2500)
  while (!(await isUp())) await new Promise(r => setTimeout(r, 3000))
  clearTimeout(notice)
  toast.dismiss(NOTICE_ID)
}

export function serverReady(): Promise<void> {
  if (!base) return Promise.resolve()
  return (ready ??= waitUntilUp())
}
