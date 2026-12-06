import request from './request.js'

const root = '/study-documents'

export const listStudyDocuments = () => request.get(root)
export const getStudyDocument = (id) => request.get(root + '/' + id)
export const moveStudyDocument = (id, folderId) => request.patch(`${root}/${id}/folder`, { folderId })
export const getStudyPageText = (id, page, signal) =>
  request.get(root + '/' + id + '/pages/' + page + '/text', { signal })
export const getStudyPageTextLayer = (id, page, signal) =>
  request.get(root + '/' + id + '/pages/' + page + '/text-layer', { signal })
export const getStudyPagePreview = (id, page, signal) =>
  request.get(root + '/' + id + '/pages/' + page + '/preview', { responseType: 'blob', signal })

export function importStudyDocument(file, folderId) {
  const form = new FormData()
  form.append('file', file)
  if (folderId) form.append('folderId', folderId)
  return request.post(root, form, { timeout: 120_000 })
}
