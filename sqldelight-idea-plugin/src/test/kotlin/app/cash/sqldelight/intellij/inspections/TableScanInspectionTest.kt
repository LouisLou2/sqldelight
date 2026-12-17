package app.cash.sqldelight.intellij.inspections

import app.cash.sqldelight.intellij.SqlDelightFixtureTestCase

class TableScanInspectionTest : SqlDelightFixtureTestCase() {
  fun testHighlightsOnlyTheFilter() {
    checkQueries(
      """
      CREATE TABLE person (id INTEGER PRIMARY KEY, name TEXT, email TEXT UNIQUE);

      byName:
      SELECT * FROM person WHERE <warning descr="This filter may cause a full table scan">name = ?</warning>;

      byAlias:
      SELECT p.id FROM person AS p WHERE <warning descr="This filter may cause a full table scan">'Jane' == p.name</warning>;

      byId:
      SELECT * FROM person WHERE id = :id;

      byEmail:
      SELECT * FROM person WHERE email = ?;
      """,
    )
  }

  fun testChecksTheLeadingColumnOfKeysAndIndexes() {
    checkQueries(
      """
      CREATE TABLE item (
        tenant INTEGER,
        id INTEGER,
        category TEXT,
        label TEXT,
        PRIMARY KEY (tenant, id),
        UNIQUE (label, tenant)
      );
      CREATE INDEX by_category ON item(category, id);

      byTenant:
      SELECT * FROM item WHERE tenant = ?;

      byLabel:
      SELECT * FROM item WHERE label = ?;

      byCategory:
      SELECT * FROM item WHERE category = ?;

      byId:
      SELECT * FROM item WHERE <warning descr="This filter may cause a full table scan">id = ?</warning>;
      """,
    )
  }

  fun testChecksConjunctionsAsOneFilter() {
    checkQueries(
      """
      CREATE TABLE person (id INTEGER PRIMARY KEY, name TEXT, city TEXT, team TEXT);
      CREATE INDEX team_index ON person(team);

      byNameAndCity:
      SELECT * FROM person WHERE <warning descr="This filter may cause a full table scan">(name = ?) AND city = ?</warning>;

      byIdAndCity:
      SELECT * FROM person WHERE id = ? AND city = ?;

      byTeam:
      SELECT * FROM person WHERE name = ? AND (city = ? AND team = ?);

      mixed:
      SELECT * FROM person WHERE name = ? AND city LIKE ?;
      """,
    )
  }

  private fun checkQueries(sql: String) {
    myFixture.enableInspections(TableScanInspection())
    myFixture.configureByText("Queries.sq", sql.trimIndent())
    myFixture.checkHighlighting()
  }
}
