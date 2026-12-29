import request from '@/utils/request'

/**
 * 干预闭环接口。
 *
 * 状态流转合法性由后端 AlertFlow 校验，非法流转抛业务异常（HTTP 200 + 非 200 code，
 * 见 utils/request.js 的信封约定）：
 *   pending → following      首次填写干预记录
 *   following → referred     填 REFERRAL 类型记录
 *   following → closed       直接结案（仅 LOW/MEDIUM 允许）
 *   referred → closed        转介后回访归档
 *   closed → *               禁止（终态）
 * HIGH/CRISIS 禁止 pending 直接 closed —— 前端按钮禁用只是提示，真正的拦截在后端。
 *
 * 注：曾有一个 `getLogs(warningId)`（GET /intervention/logs/{id}）导出，
 * 全仓没有任何调用点 —— 记录已经随 workbench 一起返回，单独取一次只会多一个
 * "两处口径可能分叉"的入口。后端也从未实现它，故一并删除而不是留着当摆设。
 */

/** 干预工作台：工单 + 已有记录 + 服务端给出的合法下一步 */
export function getWorkbench(warningId) {
  return request.get(`/intervention/workbench/${warningId}`)
}

/**
 * 写入一条干预记录（写入后工单状态可能自动前进）。
 * @param {{warningId:number|string, logType:'TALK'|'FAMILY'|'REFERRAL'|'FOLLOWUP',
 *          content:string, target?:string, contactTime?:string}} data
 */
export function addLog(data) {
  return request.post('/intervention/log', data)
}

/** 结案归档 */
export function closeAlert(data) {
  return request.post('/intervention/close', data)
}
