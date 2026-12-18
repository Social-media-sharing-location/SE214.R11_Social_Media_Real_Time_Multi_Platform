package com.socialapp.user.config;

import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class UserProfileSchemaMigrationTest {

    @Test
    void widensNarrowColumnsInConfiguredHibernateDefaultSchema() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData meta = mock(DatabaseMetaData.class);
        PreparedStatement ps = mock(PreparedStatement.class);
        ResultSet rs = mock(ResultSet.class);
        Statement alterStmt = mock(Statement.class);

        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(meta);
        when(meta.getDatabaseProductName()).thenReturn("PostgreSQL");
        when(connection.prepareStatement(anyString())).thenReturn(ps);
        when(ps.executeQuery()).thenReturn(rs);
        when(rs.next()).thenReturn(true, true);
        when(rs.getInt(1)).thenReturn(255, 1024);
        when(rs.wasNull()).thenReturn(false);
        when(connection.createStatement()).thenReturn(alterStmt);

        UserProfileSchemaMigration migration = new UserProfileSchemaMigration(dataSource, "sma_user");
        migration.widenMediaUrlColumnsIfNeeded();

        verify(ps, times(2)).setString(1, "sma_user");
        verify(ps).setString(2, "avatar_url");
        verify(ps).setString(2, "cover_url");
        verify(alterStmt).execute("ALTER TABLE \"sma_user\".user_profiles ALTER COLUMN avatar_url TYPE varchar(1024)");
        verify(alterStmt, never()).execute("ALTER TABLE \"sma_user\".user_profiles ALTER COLUMN cover_url TYPE varchar(1024)");
    }

    @Test
    void skipsInvalidConfiguredSchemaIdentifier() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData meta = mock(DatabaseMetaData.class);

        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(meta);
        when(meta.getDatabaseProductName()).thenReturn("PostgreSQL");

        UserProfileSchemaMigration migration = new UserProfileSchemaMigration(dataSource, "bad;drop table x");
        migration.widenMediaUrlColumnsIfNeeded();

        verify(connection, never()).prepareStatement(anyString());
        verify(connection, never()).createStatement();
    }
}
