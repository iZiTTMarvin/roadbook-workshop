package com.nmu.tripassistant.agent.dto;

import java.util.List;

public record PackingList(
        List<String> clothes,
        List<String> documents,
        List<String> extras
) {
}
