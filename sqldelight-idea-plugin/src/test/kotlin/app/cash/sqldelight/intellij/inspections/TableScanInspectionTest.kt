package app.cash.sqldelight.intellij.inspections

import app.cash.sqldelight.intellij.SqlDelightFixtureTestCase
import app.cash.sqldelight.intellij.inspections.suppression.SqlDelightSuppressInspectionQuickFix
import com.intellij.openapi.command.WriteCommandAction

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

  fun testResolvesIndexesAcrossFilesAndKeepsTablesSeparate() {
    myFixture.addFileToProject(
      "Schema.sq",
      """
      CREATE TABLE person (id INTEGER PRIMARY KEY, name TEXT);
      CREATE TABLE team (id INTEGER PRIMARY KEY, name TEXT);
      """.trimIndent(),
    )
    myFixture.addFileToProject("Indexes.sq", "CREATE INDEX person_name ON person(name);")
    checkQueries(
      """
      byPerson:
      SELECT * FROM person WHERE name = ?;

      byTeam:
      SELECT * FROM team WHERE <warning descr="This filter may cause a full table scan">name = ?</warning>;
      """,
    )
  }

  fun testSuppressionAppliesToOneNamedStatement() {
    checkQueries(
      """
      CREATE TABLE person (name TEXT);

      -- noinspection TableScan
      suppressed:
      SELECT * FROM person WHERE name = ?;

      byName:
      SELECT * FROM person WHERE <warning descr="This filter may cause a full table scan">name = ?</warning>;
      """,
    )
  }

  fun testSkipsUnsupportedFilters() {
    checkQueries(
      """
      CREATE TABLE person (name TEXT, city TEXT);

      allPeople:
      SELECT * FROM person;

      either:
      SELECT * FROM person WHERE name = ? OR city = ?;

      notEqual:
      SELECT * FROM person WHERE name != ?;

      different:
      SELECT * FROM person WHERE city <> 'London';

      nullName:
      SELECT * FROM person WHERE name = NULL;

      byExpression:
      SELECT * FROM person WHERE lower(name) = ?;

      byColumn:
      SELECT * FROM person WHERE name = city;
      """,
    )
  }

  fun testSkipsJoinsViewsAndSubqueries() {
    checkQueries(
      """
      CREATE TABLE person (id INTEGER PRIMARY KEY, name TEXT);
      CREATE VIEW names AS SELECT name FROM person WHERE name = 'Jane';

      fromView:
      SELECT * FROM names WHERE name = ?;

      joined:
      SELECT a.id FROM person a JOIN person b ON a.id = b.id WHERE a.name = ?;

      nested:
      SELECT * FROM person WHERE id IN (SELECT id FROM person WHERE name = ?);

      fromCte:
      WITH people AS (SELECT * FROM person WHERE name = ?) SELECT * FROM people WHERE name = ?;

      combined:
      SELECT * FROM person WHERE name = ? UNION SELECT * FROM person WHERE name = ?;
      """,
    )
  }

  fun testSuppressActionInsertsCommentBeforeQueryName() {
    val inspection = TableScanInspection()
    myFixture.enableInspections(inspection)
    val file = myFixture.configureByText(
      "Queries.sq",
      """
      CREATE TABLE person (name TEXT);

      byName:
      SELECT * FROM person WHERE <caret>name = ?;
      """.trimIndent(),
    )
    val element = file.findElementAt(myFixture.caretOffset)!!
    val fix = inspection.getBatchSuppressActions(element)
      .filterIsInstance<SqlDelightSuppressInspectionQuickFix>().single()
    WriteCommandAction.runWriteCommandAction(project) { fix.invoke(project, element) }

    myFixture.checkResult(
      """
      CREATE TABLE person (name TEXT);

      -- noinspection TableScan
      byName:
      SELECT * FROM person WHERE name = ?;
      """.trimIndent(),
    )
    myFixture.checkHighlighting()
  }

  fun testSkipsMigrations() {
    myFixture.enableInspections(TableScanInspection())
    myFixture.configureByText(
      "1.sqm",
      """
      CREATE TABLE person (name TEXT);
      SELECT * FROM person WHERE name = 'Jane';
      """.trimIndent(),
    )
    myFixture.checkHighlighting()
  }

  fun testSkipsUnresolvedColumnsAndIncompleteFilters() {
    myFixture.enableInspections(TableScanInspection())
    myFixture.configureByText(
      "Queries.sq",
      """
      CREATE TABLE person (name TEXT);

      unknown:
      SELECT * FROM person WHERE missing = ?;

      incomplete:
      SELECT * FROM person WHERE name = ;
      """.trimIndent(),
    )
    val highlights = myFixture.doHighlighting()
    assertTrue(highlights.none { it.description == "This filter may cause a full table scan" })
  }

  fun testSkipsExplicitQueryPlansAndIndexHints() {
    checkQueries(
      """
      CREATE TABLE person (name TEXT, city TEXT);
      CREATE INDEX city_index ON person(city);

      plan:
      EXPLAIN QUERY PLAN SELECT * FROM person WHERE name = ?;

      forceIndex:
      SELECT * FROM person INDEXED BY city_index WHERE name = ?;

      forceScan:
      SELECT * FROM person NOT INDEXED WHERE name = ?;
      """,
    )
  }

  private fun checkQueries(sql: String) {
    myFixture.enableInspections(TableScanInspection())
    myFixture.configureByText("Queries.sq", sql.trimIndent())
    myFixture.checkHighlighting()
  }
}
