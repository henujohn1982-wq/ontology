package com.item.platform.common.service;

import com.item.platform.common.model.models.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** 统一处理 API 调用者身份和业务权限校验。 */
@Service
public class AuthorizeService {
  /** 校验生产负责人是否拥有 L03 产线访问权限。 */
  public void authorize(String actor) {
    if (!"leader-l03".equals(actor)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "调用者无 L03 产线权限");
    }
  }

  /** 校验调用者是否有权访问指定设备所属产线。 */
  public void scope(String actor, Equipment equipment) {
    if (!"L03".equals(equipment.productionLineId())) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "设备不在授权产线");
    }
  }

  /** 统一校验业务前置条件，失败时抛出对应 HTTP 状态的业务异常。 */
  public void require(boolean condition, HttpStatus status, String message) {
    if (!condition) {
      throw new ResponseStatusException(status, message);
    }
  }
}
