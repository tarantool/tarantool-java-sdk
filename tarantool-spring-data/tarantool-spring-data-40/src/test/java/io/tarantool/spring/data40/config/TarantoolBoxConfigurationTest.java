/*
 * Copyright (c) 2026 VK DIGITAL TECHNOLOGIES LIMITED LIABILITY COMPANY
 * All Rights Reserved.
 */

package io.tarantool.spring.data40.config;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import io.tarantool.client.box.TarantoolBoxClient;
import io.tarantool.client.factory.TarantoolBoxClientBuilder;
import io.tarantool.pool.HeartbeatOpts;
import io.tarantool.pool.InstanceConnectionGroup;
import io.tarantool.spring.data.utils.Constants;
import io.tarantool.spring.data40.config.properties.TarantoolProperties;
import io.tarantool.spring.data40.utils.TarantoolTestSupport;

@SpringBootTest(classes = {TarantoolBoxConfigurationTest.Config.class})
public class TarantoolBoxConfigurationTest extends GenericTarantoolConfigurationTest {

  @MockitoBean TarantoolBoxClient client;

  @Autowired private TarantoolBoxConfiguration tarantoolBoxConfiguration;

  @DirtiesContext(methodMode = DirtiesContext.MethodMode.AFTER_METHOD)
  @RepeatedTest(10)
  void testGetBoxClientBuilder() throws IOException {
    assertEquals(properties, tarantoolBoxConfiguration.getProperties());

    final TarantoolBoxClientBuilder boxClientBuilder = tarantoolBoxConfiguration.getClientBuilder();

    if (properties.getConnectionGroups() == null) {
      assertNull(boxClientBuilder.getConnectionGroups());
    } else {
      Assertions.assertEquals(
          properties.getConnectionGroups().size(), boxClientBuilder.getConnectionGroups().size());
      List<InstanceConnectionGroup> connectionGroupsFromBuilder =
          boxClientBuilder.getConnectionGroups();
      List<InstanceConnectionGroup> connectionGroupsFromProperty =
          properties.getInstanceConnectionGroups();

      assertNotNull(connectionGroupsFromBuilder);
      assertNotNull(connectionGroupsFromProperty);
      for (int i = 0; i < connectionGroupsFromBuilder.size(); i++) {
        InstanceConnectionGroup groupFromBuilder = connectionGroupsFromBuilder.get(i);
        InstanceConnectionGroup groupFromProperty = connectionGroupsFromProperty.get(i);

        assertEquals(groupFromProperty.getAuthType(), groupFromBuilder.getAuthType());
        assertEquals(groupFromProperty.getTag(), groupFromBuilder.getTag());
        assertEquals(groupFromProperty.getSize(), groupFromBuilder.getSize());
        assertEquals(groupFromProperty.getUser(), groupFromBuilder.getUser());
        assertEquals(groupFromProperty.getPassword(), groupFromBuilder.getPassword());
        assertEquals(groupFromProperty.getPort(), groupFromBuilder.getPort());
        assertEquals(groupFromProperty.getHost(), groupFromBuilder.getHost());
      }
    }

    final HeartbeatOpts propertiesHeartbeatOpts = properties.getHeartbeatOpts();
    if (propertiesHeartbeatOpts == null) {
      assertNull(boxClientBuilder.getHeartbeatOpts());
    } else {
      HeartbeatOpts builderHeartbeatOpts = boxClientBuilder.getHeartbeatOpts();
      assertEquals(
          propertiesHeartbeatOpts.getPingInterval(), builderHeartbeatOpts.getPingInterval());
      assertEquals(
          propertiesHeartbeatOpts.getDeathThreshold(), builderHeartbeatOpts.getDeathThreshold());
      assertEquals(
          propertiesHeartbeatOpts.getInvalidationThreshold(),
          builderHeartbeatOpts.getInvalidationThreshold());
      assertEquals(propertiesHeartbeatOpts.getWindowSize(), builderHeartbeatOpts.getWindowSize());
    }

    Assertions.assertEquals(properties.getUserName(), boxClientBuilder.getUser());
    Assertions.assertEquals(properties.getPort(), boxClientBuilder.getPort());
    Assertions.assertEquals(properties.getEventLoopThreadsCount(), boxClientBuilder.getnThreads());
    Assertions.assertEquals(
        properties.getBalancerMode().toFactory(), boxClientBuilder.balancerFactory());
    Assertions.assertEquals(
        properties.isGracefulShutdownEnabled(), boxClientBuilder.isGracefulShutdown());
    Assertions.assertEquals(properties.getConnectTimeout(), boxClientBuilder.getConnectTimeout());
    Assertions.assertEquals(properties.getReconnectAfter(), boxClientBuilder.getReconnectAfter());
    Assertions.assertEquals(properties.getHost(), boxClientBuilder.getHost());
    Assertions.assertEquals(properties.getPassword(), boxClientBuilder.getPassword());
    Assertions.assertEquals(properties.isFetchSchema(), boxClientBuilder.isFetchSchema());
    Assertions.assertEquals(
        properties.isIgnoreOldSchemaVersion(), boxClientBuilder.isIgnoreOldSchemaVersion());

    testProperties =
        TarantoolTestSupport.writeTestPropertiesYaml(Constants.DEFAULT_PROPERTY_FILE_NAME);
  }

  @Configuration
  @EnableConfigurationProperties(TarantoolProperties.class)
  @Import(TarantoolBoxConfiguration.class)
  static class Config {}
}
