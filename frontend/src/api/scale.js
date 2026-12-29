import request from '@/utils/request'

/**
 * 量表接口。
 *
 * 题目一律由服务端下发，前端不本地查表 —— 这样题库、题序、分值、反向计分标记
 * 都在服务端可控，量表升级不需要发版。
 */

/** 全部量表元信息（名称、题数、级别、分值域） */
export function getPapers() {
  return request.get('/scale/papers')
}

/** 单张量表的题目（仅用于预览，正式答题走 /assessment/start 下发） */
export function getQuestions(paperCode) {
  return request.get(`/scale/paper/${paperCode}/questions`)
}
