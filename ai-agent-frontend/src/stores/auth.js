import { ref } from 'vue'
import { getSession } from '../api/auth.js'

// 本地缓存用于会话检查暂时失败时保留当前界面，实际登录态由服务端确认。
const AUTH_KEY = 'ai-agent-auth'
const USERNAME_KEY = 'ai-agent-username'
const storage = typeof window === 'undefined' ? null : window.localStorage

export const isAuthenticated = ref(storage?.getItem(AUTH_KEY) === '1')

export const currentUsername = ref(storage?.getItem(USERNAME_KEY) || '')

let sessionCheck

export function restoreAuth() {
  sessionCheck ??= getSession().then((session) => {
    if (session?.userId) setAuth(session.username)
  }).catch((error) => {
    if (error.response?.status === 401) {
      clearAuth()
    } else {
      // 请求失败可能只是暂时断网，在下次导航时重试。
      sessionCheck = undefined
    }
  })
  return sessionCheck
}

export function setAuth(username) {
  storage?.setItem(AUTH_KEY, '1')
  storage?.setItem(USERNAME_KEY, username || '')
  currentUsername.value = username || ''
  isAuthenticated.value = true
}

export function clearAuth() {
  storage?.removeItem(AUTH_KEY)
  storage?.removeItem(USERNAME_KEY)
  currentUsername.value = ''
  isAuthenticated.value = false
}
