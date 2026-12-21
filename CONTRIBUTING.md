# Contributing to StockFlow

StockFlow is an early-stage inventory and order management application. Contributions that improve correctness, maintainability, documentation, and tests are welcome.

## Development setup

- Java 21
- Maven 3.9 or a compatible newer version
- Python 3 (for the development workflow tests)

```sh
mvn -B verify
python3 -m unittest discover -s automation -p 'test_*.py'
```

The main branch contains the application scaffold. Before implementing a planned feature, check existing issues and pull requests to avoid overlapping changes.

## Submitting a change

1. Open or identify a relevant issue and describe the intended behavior.
2. Create a focused branch from the current main branch.
3. Add tests for behavior changes, including expected failures and boundary cases.
4. Run the verification commands above.
5. Open a pull request with a summary, test results, and remaining limitations.

Keep secrets, credentials, personal information, and generated build outputs out of commits. Be clear about tooling or assistance used when relevant to reviewing the change.

## 日本語

StockFlowへの貢献を歓迎します。変更を始める前にIssue・Pull Requestを確認し、重複を避けてください。

Java 21とMavenを使用し、変更内容に応じたテストを追加してください。上記の検証コマンドを実行した後、変更概要・テスト結果・制約をPull Requestに記載してください。
