(ns top.kzre.krro.plugin.vcs.core-test
  (:require
   [clojure.string :as str]
   [clojure.test :refer :all]
   [top.kzre.krro.core.command :as cmd]
   [top.kzre.krro.core.message :as msg]
   [top.kzre.krro.core.plugin :as plugin]
   [top.kzre.krro.core.project :as proj]
   [top.kzre.krro.plugin.vcs.core :as vcs]
   [top.kzre.krro.plugin.vcs.internal.protocol :as proto]))

(use-fixtures :each
              (fn [f]
                (proj/init-project!)
                (reset! plugin/plugin-registry [])
                (reset! msg/messages [])
                ;; 由于插件顶层已注册，这里只需调用 init 确保命令已注册
                (vcs/init)
                (f)))

;; ── 辅助函数 ─────────────────────────────────────────
(defn- user-data [project]
  (reduce dissoc project @proj/protected-keys))

(deftest test-vcs-plugin-init
  (let [vcs-data (:krro/vcs @proj/project)]
    (is (some? vcs-data))
    (is (= "main" (proto/current-branch vcs-data)))
    (is (= 1 (count (proto/log vcs-data))))))

(deftest test-commit
  (proj/update-project! #(assoc % :data 42))
  ;; 通过命令系统执行（传入参数绕过交互）
  (cmd/execute-command! proj/project :krro.command/vcs-commit "Add data")
  (let [vcs-data (:krro/vcs @proj/project)
        log (proto/log vcs-data)]
    (is (= 2 (count log)))
    (is (= "Add data" (get-in (last log) [:meta :message])))
    (is (= 42 (get-in (last log) [:data :data])))))

(deftest test-checkout
  (proj/update-project! #(assoc % :x 1))
  (cmd/execute-command! proj/project :krro.command/vcs-commit "first")
  (let [vcs-data (:krro/vcs @proj/project)
        first-commit-id (-> (proto/log vcs-data) last :id)]
    (proj/update-project! #(assoc % :x 2))
    (cmd/execute-command! proj/project :krro.command/vcs-commit "second")
    ;; checkout to first commit
    (cmd/execute-command! proj/project :krro.command/vcs-checkout first-commit-id)
    (is (= 1 (:x @proj/project)))))

(deftest test-branch
  (cmd/execute-command! proj/project :krro.command/vcs-branch "dev")
  (let [vcs-data (:krro/vcs @proj/project)
        branches (proto/branches vcs-data)]
    (is (contains? branches "dev"))
    (is (= (get-in vcs-data [:head-snapshot-id])
           (:head-id (get branches "dev"))))))

(deftest test-tag
  (cmd/execute-command! proj/project :krro.command/vcs-tag "v1.0")
  (let [vcs-data (:krro/vcs @proj/project)]
    (is (contains? (:tags vcs-data) "v1.0"))
    (is (= (:head-snapshot-id vcs-data) (get-in vcs-data [:tags "v1.0"])))))

(deftest test-merge
  (cmd/execute-command! proj/project :krro.command/vcs-commit "Initial")
  (cmd/execute-command! proj/project :krro.command/vcs-branch "feature")
  (proj/update-project! #(assoc % :feature :done))
  (cmd/execute-command! proj/project :krro.command/vcs-commit "Feature work")
  (cmd/execute-command! proj/project :krro.command/vcs-checkout "main")
  (cmd/execute-command! proj/project :krro.command/vcs-merge "feature")
  (is (= :done (:feature @proj/project)))
  ;; 合并提交应产生新的提交
  (let [log (proto/log (:krro/vcs @proj/project))]
    (is (some #(str/includes? (get-in % [:meta :message]) "Merge branch 'feature'") log))))

(deftest test-log
  (cmd/execute-command! proj/project :krro.command/vcs-commit "First")
  (cmd/execute-command! proj/project :krro.command/vcs-commit "Second")
  ;; 执行日志命令（无参数），应输出消息
  (reset! msg/messages [])
  (cmd/execute-command! proj/project :krro.command/vcs-log)
  (is (some #(and (= (:type %) :info)
                  (str/includes? (:content %) "VCS Log"))
            @msg/messages)))

(deftest test-current-branch
  (cmd/execute-command! proj/project :krro.command/vcs-branch "test-branch")
  (cmd/execute-command! proj/project :krro.command/vcs-checkout "test-branch")
  (reset! msg/messages [])
  (cmd/execute-command! proj/project :krro.command/vcs-current-branch)
  (is (some #(and (= (:type %) :info)
                  (str/includes? (:content %) "test-branch"))
            @msg/messages)))

(deftest test-diff
  (cmd/execute-command! proj/project :krro.command/vcs-commit "Base")
  (let [base-id (:head-snapshot-id (:krro/vcs @proj/project))]
    (proj/update-project! #(assoc % :changed true))
    (cmd/execute-command! proj/project :krro.command/vcs-commit "Changed")
    (let [changed-id (:head-snapshot-id (:krro/vcs @proj/project))]
      (reset! msg/messages [])
      (cmd/execute-command! proj/project :krro.command/vcs-diff base-id changed-id)
      (is (some #(and (= (:type %) :info)
                      (str/includes? (:content %) "Diff"))
                @msg/messages)))))