package com.algorecall.ai;

import java.util.List;

public record AiStudyPlanResponse(ImportPlan plan, String summary, List<String> warnings) {
}
