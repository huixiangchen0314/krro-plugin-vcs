(ns top.kzre.krro.plugin.vcs.internal.protocol
  "版本控制核心行为协议。
   IAssetResolver 允许插件将项目数据分解为语义资产块，以支持资产级别的差异比较与合并。
   IVCTree 提供 Git 风格的操作，基于资产语义而非整个项目 blob。")

(defprotocol IAssetResolver
  (resolve-assets [this project-data]
    "将 project-data 分解为资产块。
     返回一个 map，键为资产路径（向量，如 [:meshes \"cube\"]），值为资产数据。
     资产路径全局唯一，用于标识独立的可合并单元。")
  (assemble-project [this asset-map]
    "从资产 map 重新构建项目数据。
     是 resolve-assets 的逆操作。"))

(defprotocol IVCTree
  (commit! [this message]
    "将当前项目状态保存为一次提交，返回新的 IVCTree。")
  (checkout! [this ref]
    "将项目状态切换到指定的提交 ID 或分支名，返回新的 IVCTree。")
  (create-branch! [this name]
    "在当前 HEAD 处创建一个新分支，返回新的 IVCTree。")
  (merge-branch! [this branch-name]
    "将指定分支合并到当前分支。可能产生冲突。
     返回 {:status :ok/:conflict, :tree new-tree, :conflicts [...]}。")
  (create-tag! [this name]
    "为当前 HEAD 创建一个命名标签，返回新的 IVCTree。")
  (log [this]
    "返回当前分支的提交历史，每个元素为包含 :id, :data, :meta 的快照 map。")
  (current-branch [this] "返回当前分支名。")
  (branches [this]
    "返回所有分支的 map，键为分支名，值为 BranchRef。")
  (diff [this snapshot-a snapshot-b]
    "比较两个快照，返回按资产路径索引的差异 map。
     每个差异为 {:before before-data :after after-data}。"))