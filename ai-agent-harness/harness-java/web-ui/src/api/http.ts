import axios from 'axios'

// REST 请求（开发模式经 vite proxy，生产模式同源直连）
export const http = axios.create({
  baseURL: '/api',
  timeout: 600_000
})
