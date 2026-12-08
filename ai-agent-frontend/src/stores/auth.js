import { ref } from 'vue'
import { getSession } from '../api/auth.js'
import { forgetDocumentCaches } from '../utils/documentCache.js'

// 本地缓存用于会话检查暂时失败时保留当前界面，实际登录态由服务端确认。
const AUTH_KEY = 'ai-agent-auth'
const USERNAME_KEY = 'ai-agent-username'
// Retain the last verified account to detect an account switch after signing out.
const LAST_USER_ID_KEY = 'ai-agent-user-id'
const storage = typeof window === 'undefined' ? null : window.localStorage

export const isAuthenticated = ref(storage?.getItem(AUTH_KEY) === '1')

export const currentUsername = ref(storage?.getItem(USERNAME_KEY) || '')
export const currentUserId = ref(null)

let sessionCheck

export function restoreAuth() {
  if (sessionCheck) return sessionCheck
  const request = getSession().then((session) => {
    if (sessionCheck === request && session?.userId) setAuth(session.username, session.userId)
  }).catch((error) => {
    if (sessionCheck !== request) return
    if (error.response?.status === 401) {
      clearAuth()
    } else {
      // 请求失败可能只是暂时断网，在下次导航时重试。
      sessionCheck = undefined
    }
  })
  sessionCheck = request
  return request
}

export function setAuth(username, userId) {
  const previous = storage?.getItem(LAST_USER_ID_KEY)
  if (previous && previous !== userId) void forgetDocumentCaches(previous).catch(() => {})
  storage?.setItem(AUTH_KEY, '1')
  storage?.setItem(USERNAME_KEY, username || '')
  storage?.setItem(LAST_USER_ID_KEY, userId)
  currentUserId.value = userId
  currentUsername.value = username || ''
  isAuthenticated.value = true
  sessionCheck = Promise.resolve()
}

function resetAuth() {
  currentUserId.value = null
  currentUsername.value = ''
  isAuthenticated.value = false
  sessionCheck = undefined
}

export function clearAuth() {
  resetAuth()
  storage?.removeItem(AUTH_KEY)
  storage?.removeItem(USERNAME_KEY)
}

if (typeof window !== 'undefined') {
  window.addEventListener('storage', ({ key, storageArea }) => {
    if (storageArea !== storage || (key !== AUTH_KEY && key !== LAST_USER_ID_KEY && key !== null)) return
    const signedIn = storage.getItem(AUTH_KEY) === '1'
    if (!signedIn || storage.getItem(LAST_USER_ID_KEY) !== currentUserId.value) resetAuth()
  })
}
