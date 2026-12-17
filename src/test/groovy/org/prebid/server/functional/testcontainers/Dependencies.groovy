package org.prebid.server.functional.testcontainers

import io.floci.testcontainers.FlociContainer
import org.prebid.server.functional.testcontainers.container.NetworkServiceContainer
import org.prebid.server.functional.util.SystemProperties
import org.testcontainers.containers.InfluxDBContainer
import org.testcontainers.containers.MySQLContainer
import org.testcontainers.containers.Network
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.lifecycle.Startables
import org.testcontainers.utility.DockerImageName

class Dependencies {

    private static final Boolean IS_LAUNCH_CONTAINERS = Boolean.valueOf(
            SystemProperties.getPropertyOrDefault("launchContainers", "false"))

    static final Network network = Network.newNetwork()

    static final MySQLContainer mysqlContainer = new MySQLContainer<>("mysql:8.0.30")
            .withConfigurationOverride("org/prebid/server/functional/")
            .withDatabaseName("prebid")
            .withUsername("prebid")
            .withPassword("prebid")
            .withInitScript("org/prebid/server/functional/db_mysql_schema.sql")
            .withNetwork(network)

    static final PostgreSQLContainer postgresqlContainer = new PostgreSQLContainer<>("postgres:16.0")
            .withDatabaseName("prebid")
            .withUsername("prebid")
            .withPassword("prebid")
            .withInitScript("org/prebid/server/functional/db_psql_schema.sql")
            .withNetwork(network)

    static final InfluxDBContainer influxdbContainer = new InfluxDBContainer<>(DockerImageName.parse("influxdb:1.8.10"))
            .withUsername("prebid")
            .withPassword("prebid")
            .withAuthEnabled(false)
            .withDatabase("prebid")
            .withNetwork(network)

    static final NetworkServiceContainer networkServiceContainer = new NetworkServiceContainer()
            .withNetwork(network)

    static FlociContainer flociContainer

    static void start() {
        if (IS_LAUNCH_CONTAINERS) {
            flociContainer = new FlociContainer(DockerImageName.parse("floci/floci:2.6.0"))
                    .withNetwork(network)
            Startables.deepStart([networkServiceContainer, mysqlContainer, flociContainer, influxdbContainer]).join()
        }
    }

    static void stop() {
        if (IS_LAUNCH_CONTAINERS) {
            [networkServiceContainer, mysqlContainer, flociContainer, influxdbContainer]
                    .parallelStream()
                    .forEach({ it.stop() })
        }
    }

    private Dependencies() {} // should not be instantiated
}
