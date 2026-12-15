const TOPICS: Record<string, string> = {
  'eight-immortals': '八仙过海',
  'qi-jiguang': '戚继光·蓬莱练兵',
  'su-shi': '苏轼·登州海市',
}

const STEPS: Record<string, string> = {
  'guide:direction:1': '采用方向 1',
  'guide:direction:2': '采用方向 2',
  'guide:direction:3': '采用方向 3',
  'guide:script': '确认剧本并生成分镜',
  'guide:board': '确认分镜',
  'guide:lock:1': '锁定第 1 镜',
  'guide:partial:1': '重生成第 1 镜',
  'guide:unlock': '解除锁定',
  'guide:export': '导出六 Sheet Excel',
  'guide:project': '建立项目并进入编辑器',
  'guide:image': '生成这个标题的画面',
  'guide:video': '生成这个标题的短视频',
}

export function guideLabel(content: string): string {
  if (content.startsWith('guide:topic:')) return TOPICS[content.slice('guide:topic:'.length)] || '已准备的标题'
  return STEPS[content] || content
}
