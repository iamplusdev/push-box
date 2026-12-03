import request from '@/utils/request'

export function getChannels() {
  return request({
    url: '/admin/channels',
    method: 'GET'
  })
}

export function getChannelDetail(channelNo: string) {
  return request({
    url: `/admin/channels/${channelNo}`,
    method: 'GET'
  })
}

/** 建频道：必须落在已注册设备所在的空间（group_id）下，否则设备侧永远查不到。 */
export function createChannel(payload: {
  groupId: string
  name: string
  maxLevel: string
  maxImages: number
}) {
  return request({
    url: '/admin/channels',
    method: 'POST',
    data: payload
  })
}

export function deleteChannel(channelNo: string) {
  return request({
    url: `/admin/channels/${channelNo}`,
    method: 'DELETE'
  })
}
