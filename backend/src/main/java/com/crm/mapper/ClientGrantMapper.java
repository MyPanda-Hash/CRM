package com.crm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.crm.entity.ClientGrant;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface ClientGrantMapper extends BaseMapper<ClientGrant> {

    @Select("SELECT client_id FROM crm_client_grant WHERE user_id = #{userId}")
    List<Long> findClientIdsByUser(@Param("userId") Long userId);
}
