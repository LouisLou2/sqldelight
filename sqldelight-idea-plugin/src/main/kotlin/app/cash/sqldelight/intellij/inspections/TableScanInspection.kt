package app.cash.sqldelight.intellij.inspections

import app.cash.sqldelight.core.lang.SqlDelightQueriesFile
import app.cash.sqldelight.core.lang.util.childOfType
import com.alecstrong.sql.psi.core.psi.SqlBinaryEqualityExpr
import com.alecstrong.sql.psi.core.psi.SqlBindExpr
import com.alecstrong.sql.psi.core.psi.SqlColumnDef
import com.alecstrong.sql.psi.core.psi.SqlColumnExpr
import com.alecstrong.sql.psi.core.psi.SqlCreateIndexStmt
import com.alecstrong.sql.psi.core.psi.SqlCreateTableStmt
import com.alecstrong.sql.psi.core.psi.SqlExpr
import com.alecstrong.sql.psi.core.psi.SqlIndexedColumn
import com.alecstrong.sql.psi.core.psi.SqlLiteralExpr
import com.alecstrong.sql.psi.core.psi.SqlStmt
import com.alecstrong.sql.psi.core.psi.SqlStmtList
import com.alecstrong.sql.psi.core.psi.SqlTypes
import com.alecstrong.sql.psi.core.psi.SqlVisitor
import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.LocalInspectionToolSession
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElementVisitor

internal class TableScanInspection : LocalInspectionTool() {
  override fun buildVisitor(
    holder: ProblemsHolder,
    isOnTheFly: Boolean,
    session: LocalInspectionToolSession,
  ): PsiElementVisitor = ensureReady(session.file) {
    if (sqlDelightFile !is SqlDelightQueriesFile) return PsiElementVisitor.EMPTY_VISITOR

    val indexes by lazy {
      sqlDelightFile.schema(SqlCreateIndexStmt::class).groupBy { it.tableName?.name }
    }

    object : SqlVisitor() {
      override fun visitStmt(o: SqlStmt) = ignoreInvalidElements {
        if (o.parent !is SqlStmtList) return@ignoreInvalidElements
        val query = o.compoundSelectStmt ?: return@ignoreInvalidElements
        if (query.withClause != null) return@ignoreInvalidElements
        val select = query.selectStmtList.singleOrNull() ?: return@ignoreInvalidElements
        if (select.childOfType(SqlTypes.WHERE) == null) return@ignoreInvalidElements
        val where = select.exprList.singleOrNull() ?: return@ignoreInvalidElements
        val source = select.joinClause?.tableOrSubqueryList?.singleOrNull() ?: return@ignoreInvalidElements
        val table = source.tableName?.reference?.resolve()?.parent as? SqlCreateTableStmt ?: return@ignoreInvalidElements
        val column = where.equalityColumn() ?: return@ignoreInvalidElements
        if (column.parent != table || column.hasKey()) return@ignoreInvalidElements

        val name = column.columnName.name
        if (table.tableConstraintList.any { it.indexedColumnList.startsWithColumn(name) }) return@ignoreInvalidElements
        if (indexes[table.tableName.name].orEmpty().any { it.indexedColumnList.startsWithColumn(name) }) return@ignoreInvalidElements

        holder.registerProblem(where, "This filter may cause a full table scan")
      }
    }
  }

  private fun SqlExpr.equalityColumn(): SqlColumnDef? {
    if (this !is SqlBinaryEqualityExpr) return null
    if (childOfType(SqlTypes.EQ) == null && childOfType(SqlTypes.EQ2) == null) return null
    val operands = getExprList()
    if (operands.size != 2) return null
    val (left, right) = operands
    val column = when {
      left is SqlColumnExpr && right.isValue() -> left
      right is SqlColumnExpr && left.isValue() -> right
      else -> return null
    }
    return column.columnName.reference?.resolve()?.parent as? SqlColumnDef
  }

  private fun SqlExpr.isValue() = this is SqlBindExpr ||
    (this is SqlLiteralExpr && literalValue.childOfType(SqlTypes.NULL) == null)

  private fun SqlColumnDef.hasKey() = columnConstraintList.any {
    it.childOfType(SqlTypes.PRIMARY) != null || it.childOfType(SqlTypes.UNIQUE) != null
  }

  private fun List<SqlIndexedColumn>.startsWithColumn(name: String) =
    (firstOrNull()?.expr as? SqlColumnExpr)?.columnName?.name == name
}
