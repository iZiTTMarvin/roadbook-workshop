package com.nmu.tripassistant.trip.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

@TableName("trip_plan_version")
public class TripPlanVersion {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String taskId;
    private Integer versionNo;
    private String itineraryJson;
    private String budgetJson;
    private String packingJson;
    private String critiqueJson;
    private String revisionNotes;
    private String summary;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }
    public Integer getVersionNo() { return versionNo; }
    public void setVersionNo(Integer versionNo) { this.versionNo = versionNo; }
    public String getItineraryJson() { return itineraryJson; }
    public void setItineraryJson(String itineraryJson) { this.itineraryJson = itineraryJson; }
    public String getBudgetJson() { return budgetJson; }
    public void setBudgetJson(String budgetJson) { this.budgetJson = budgetJson; }
    public String getPackingJson() { return packingJson; }
    public void setPackingJson(String packingJson) { this.packingJson = packingJson; }
    public String getCritiqueJson() { return critiqueJson; }
    public void setCritiqueJson(String critiqueJson) { this.critiqueJson = critiqueJson; }
    public String getRevisionNotes() { return revisionNotes; }
    public void setRevisionNotes(String revisionNotes) { this.revisionNotes = revisionNotes; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
