import request, { type RequestOptions } from '@/utils/request'

export function getDevices(opts?: RequestOptions) {
  return request({
    url: '/admin/devices',
    method: 'GET',
    ...opts
  })
}

export function revokeDevice(deviceId: string) {
  return request({
    url: `/admin/devices/${deviceId}`,
    method: 'DELETE'
  })
}
