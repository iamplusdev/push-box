import request, { type RequestOptions } from '@/utils/request'

export interface MessageRow {
  seq: number
  msg_id: string
  channel_no: string
  channel_name: string | null
  group_id: string
  sender_id: string
  sender_name: string | null
  msg_type: string
  title: string | null
  summary: string | null
  body: string
  level: string | null
  media_status: string
  created_at: number
}

export interface MessageQueryParams {
  since: number
  until: number
  /** seq 游标：只返回 seq 严格小于它的更早消息，0/缺省表示第一页 */
  before?: number
  channel_no?: string
  type?: string
  limit?: number
}

export interface OverviewStats {
  total_channels: number
  active_channels: number
  total_devices: number
  active_devices: number
  live_messages: number
  messages_today: number
}

export interface TrendPoint {
  day: string
  count: number
}

export function listMessages(
  params: MessageQueryParams,
  opts?: RequestOptions
): Promise<{ count: number; messages: MessageRow[] }> {
  return request({ url: '/admin/messages', method: 'GET', params, ...opts })
}

export function getOverview(opts?: RequestOptions): Promise<{ stats: OverviewStats; trend: TrendPoint[] }> {
  return request({ url: '/admin/overview', method: 'GET', ...opts })
}
