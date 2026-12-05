package com.ratingservice.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

@FeignClient(name = "user-service", contextId = "userUploadClient", path = "/users/uploads")
public interface UserUploadClient {

  @DeleteMapping("/images")
  void deleteImage(
      @RequestHeader("Authorization") String authorization,
      @RequestParam("publicId") String publicId
  );
}
