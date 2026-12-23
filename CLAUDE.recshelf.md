# RecShelf フォークの作業ルール

このリポジトリは [BeerEgg2001/Komorebi](https://github.com/BeerEgg2001/Komorebi) のフォーク。`main` は本家の写しで、改造は `recshelf` ブランチ(既定)で行う。
本家の `CLAUDE.md` と食い違うときは、このファイルを優先する。

## このフォークでは、PR を作らない

フォークで PR を作る画面は、送り先の初期値が本家になる。誤って本家に出さないために、次のようにする。

- 人も AI も、基本は PR を作らない。AI は PR の作成を勧めず、push のあとに表示される PR 作成のリンクも案内しない
- AI は作業ブランチ(`claude/…`)に push し、GitHub Actions の成功を確かめてから、`recshelf` へのマージを提案する
- 利用者が了承したら、AI が直接マージする
- PR がどうしても必要なときは、AI が先に送り先(`nabezo7/Komorebi` の `recshelf`)を示して、了承を得る
