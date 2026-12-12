package com.g5.scribe.service;
import com.g5.scribe.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.PageRequest;
import java.time.*;
@Service @EnableScheduling
public class RetentionService {
 @org.springframework.beans.factory.annotation.Value("${scribe.draft-ttl-hours:24}") private long ttl;
 private final ScribeJobRepository jobs;private final ScribeDraftRepository drafts;
 public RetentionService(ScribeJobRepository jobs,ScribeDraftRepository drafts){this.jobs=jobs;this.drafts=drafts;}
 @Scheduled(fixedDelayString="${scribe.retention-check-ms:3600000}") @Transactional
 public void purgeExpired(){
  for(var candidate:jobs.expiredCandidates(Instant.now().minus(Duration.ofHours(ttl)),PageRequest.of(0,100))){
   var job=jobs.findLocked(candidate.id).orElse(null);if(job==null||job.validatedAt!=null)continue;
   job.transcription=null;drafts.findByJobId(job.id).ifPresent(drafts::delete);
  }
 }
}
