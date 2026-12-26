package com.nmu.tripassistant.agent.trace;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Select;

public interface AiAgentTraceMapper extends BaseMapper<AiAgentTrace> {

    @Select("SELECT COALESCE(SUM(token_usage), 0) FROM ai_agent_trace")
    Long sumTokenUsage();
}
