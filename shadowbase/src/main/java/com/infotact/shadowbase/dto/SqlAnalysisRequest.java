package com.infotact.shadowbase.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SqlAnalysisRequest {

    private Long sessionId;
    private String sql;
}
