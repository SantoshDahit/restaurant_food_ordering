import api from './axios'
import type { FileResponse } from '@/types'

const MAX_EDGE = 1200

/** Shrink a photo in the browser: phone pictures are several MB, the menu needs far less. */
async function shrink(file: File): Promise<Blob> {
  const bitmap = await createImageBitmap(file)
  const scale = Math.min(1, MAX_EDGE / Math.max(bitmap.width, bitmap.height))
  const canvas = document.createElement('canvas')
  canvas.width = Math.round(bitmap.width * scale)
  canvas.height = Math.round(bitmap.height * scale)
  const ctx = canvas.getContext('2d')!
  ctx.fillStyle = '#ffffff' // JPEG has no transparency
  ctx.fillRect(0, 0, canvas.width, canvas.height)
  ctx.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
  bitmap.close()
  return new Promise((resolve, reject) =>
    canvas.toBlob(b => (b ? resolve(b) : reject(new Error('Could not read image'))), 'image/jpeg', 0.82))
}

/** The backend returns host-relative image URLs; point them at the API's host. */
function absolute(file: FileResponse): FileResponse {
  if (!file.url?.startsWith('/')) return file
  const apiBase = new URL(api.defaults.baseURL!, window.location.origin)
  return { ...file, url: apiBase.origin + file.url }
}

export const fileApi = {
  upload: async (file: File): Promise<{ code: string; url: string }> => {
    const form = new FormData()
    form.append('file', await shrink(file), 'image.jpg')
    const saved = await api.post<FileResponse>('/files/upload', form, {
      headers: { 'Content-Type': 'multipart/form-data' },
    }).then(r => absolute(r.data))
    return { code: saved.code, url: saved.url }
  },

  get: (code: string): Promise<FileResponse> =>
    api.get<FileResponse>(`/files/${code}`).then(r => absolute(r.data)),
}
