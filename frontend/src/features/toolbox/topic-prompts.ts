import type { StoryTopic } from '@/features/creation/topics'

export const BLANK_BRIEF = `【创作简报】
题材：
受众：
渠道：
目标：
时长：30
画幅：16:9
资料：
来源：
`

/** Optional audience, channel and goal stay blank. Sources travel with the topic. */
export function topicConversationPrompt(topic: StoryTopic): string {
  const sources = topic.sources
    .map((source) => `- ${source.id} | ${source.title} | ${source.url} | ${source.license}`)
    .join('\n')
  return `【创作简报】
题材：${topic.theme}
受众：
渠道：
目标：
时长：30
画幅：16:9
资料：
${topic.materials}
来源：
${sources}

请先给出 2 到 3 个故事方向。我确认方向后，再写剧本和分镜。`
}
