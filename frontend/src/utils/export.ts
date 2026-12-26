import { api } from '../api'

function saveBlob(blob: Blob, filename: string) {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  a.remove()
  URL.revokeObjectURL(url)
}

export async function exportRoadbookFile(taskId: string, kind: 'md' | 'html', version: number) {
  const blob: Blob = (kind === 'md'
    ? await api.exportMd(taskId, version)
    : await api.exportHtml(taskId, version)) as any
  saveBlob(blob, `roadbook-v${version}.${kind}`)
}

export async function exportRoadbookPdf(taskId: string, version: number) {
  const { default: html2pdf } = await import('html2pdf.js')
  let iframe: HTMLIFrameElement | null = null
  try {
    const blob: Blob = (await api.exportHtml(taskId, version)) as any
    const html = await blob.text()
    iframe = document.createElement('iframe')
    iframe.style.cssText = 'position:fixed;left:-99999px;top:0;width:780px;height:1200px;border:0;opacity:0;pointer-events:none;'
    document.body.appendChild(iframe)
    const doc = iframe.contentDocument
    if (!doc) throw new Error('无法初始化 PDF 渲染容器')
    doc.open()
    doc.write(html)
    doc.close()
    await new Promise((r) => setTimeout(r, 80))
    await html2pdf()
      .set({
        margin: 10,
        filename: `roadbook-v${version}.pdf`,
        image: { type: 'jpeg', quality: 0.96 },
        html2canvas: { scale: 2, useCORS: true, scrollY: 0 },
        jsPDF: { unit: 'mm', format: 'a4', orientation: 'portrait' },
        pagebreak: { mode: ['avoid-all', 'css'] },
      })
      .from(doc.body)
      .save()
  } finally {
    if (iframe && iframe.parentNode) iframe.parentNode.removeChild(iframe)
  }
}
