import axios, { type AxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'
import router from '@/router'
import { useAuthStore } from '@/stores/auth'

declare module 'axios' {
  export interface AxiosRequestConfig {
    /** 列表类加载自己会在正文里给出错误行与重试，不再弹全局 toast。 */
    skipErrorToast?: boolean
  }
}

export type RequestOptions = Pick<AxiosRequestConfig, 'skipErrorToast'>

/** 把请求错误翻成一句能照着做的话：列表页的错误行和全局 toast 共用同一套口径。 */
export function describeRequestError(error: any): string {
  const data = error?.response?.data
  // 服务端的 hint 有的本来就是人话（频道已归档、缺少设备 token），有的只是资源名（"channel"）。
  // 后者直接弹出来就是 "not_found"，所以 404 统一换成一句能照着做的提示。
  if (data?.error === 'not_found') return '请求的资源不存在，可能已被删除，请刷新后重试'
  if (data?.error === 'invalid_param' && data?.hint) return data.hint
  if (error?.code === 'ECONNABORTED') return '请求超时，服务端没有响应，请稍后重试'
  if (!error?.response) return '连不上服务端，请检查网络或服务是否在运行'
  const status = error.response.status
  if (status >= 500) return `服务端异常（${status}），请稍后重试`
  return data?.error || error.message || '请求失败'
}

const service = axios.create({
  baseURL: '/api/v1',
  timeout: 10000,
  headers: {
    'Content-Type': 'application/json'
  }
})

// 请求拦截器：自动添加 token
service.interceptors.request.use(
  config => {
    const token = localStorage.getItem('admin_token')
    if (token) {
      config.headers.Authorization = `Bearer ${token}`
    }
    return config
  },
  error => {
    console.error('Request error:', error)
    return Promise.reject(error)
  }
)

// 响应拦截器：统一处理错误
service.interceptors.response.use(
  response => {
    return response.data
  },
  error => {
    if (!error.config?.skipErrorToast) {
      ElMessage({ message: describeRequestError(error), type: 'error', grouping: true })
    }
    
    // 401 未授权：清掉登录态并带着当前地址回登录页，登录成功后能回到被打断的那一页。
    // 走 router 而不是整页刷新：store 里的 token 也要一并清掉，否则路由守卫仍认为已登录。
    if (error.response?.status === 401) {
      useAuthStore().logout()
      const current = router.currentRoute.value
      if (current.path !== '/login') {
        router.replace({ path: '/login', query: { redirect: current.fullPath } })
      }
    }
    
    return Promise.reject(error)
  }
)

export default service
