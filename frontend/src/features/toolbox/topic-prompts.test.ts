import { describe, expect, it } from 'vitest'

import { STORY_TOPICS } from '@/features/creation/topics'

import { topicConversationPrompt } from './topic-prompts'

describe('Yantai topic prompts', () => {
  it('turns the three presets into optional briefs', () => {
    expect(STORY_TOPICS.map((topic) => topic.title)).toEqual(['八仙过海', '戚继光·蓬莱练兵', '苏轼·登州海市'])
    for (const topic of STORY_TOPICS) {
      const prompt = topicConversationPrompt(topic)
      expect(prompt).toContain('【创作简报】')
      expect(prompt).toContain(topic.theme)
      expect(prompt).toContain('受众：\n')
      expect(prompt).toContain(topic.sources[0].id)
      expect(prompt).toContain('确认方向')
    }
  })
})
