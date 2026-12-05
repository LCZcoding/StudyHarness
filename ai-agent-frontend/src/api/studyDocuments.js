import request from './request.js'

const root = '/study-documents'

export const listStudyDocuments = () => request.get(root)
export const getStudyDocument = (id) => request.get(root + '/' + id)
export const getStudyPageText = (id, page, signal) =>
  request.get(root + '/' + id + '/pages/' + page + '/text', { signal })
export const getStudyPagePreview = (id, page, signal) =>
  request.get(root + '/' + id + '/pages/' + page + '/preview', { responseType: 'blob', signal })

export function importStudyDocument(file) {
  const form = new FormData()
  form.append('file', file)
  return request.post(root, form, { timeout: 120_000 })
}
